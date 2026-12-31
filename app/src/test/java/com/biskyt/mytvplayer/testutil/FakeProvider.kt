package com.biskyt.mytvplayer.testutil

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPOutputStream
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer

/**
 * A fake Xtream Codes provider (with an XMLTV guide) for tests. Channel lists can be changed between requests.
 * [now]: the time its guide and catch-up are made from. A test that checks shown times works them out from it, not from
 * its own clock: a minute can turn between the two (GuideFreshnessUiTest failed on CI so, 2026-11-24).
 */
class FakeProvider(val now: Long = System.currentTimeMillis()) : Dispatcher() {
    val server = MockWebServer().apply { dispatcher = this@FakeProvider }
    val url: String get() = server.url("/").toString()

    var categories = listOf("1" to "UK | ENTERTAINMENT", "2" to "UK | SPORT", "3" to "FR: CINEMA", "4" to "|AR| NEWS")

    /** stream id, number, name, category id, provider epg id */
    var streams = listOf(
        Stream(101, 1, "UK: CHANNEL ONE HD", "1", "one.uk", archiveDays = 3),
        Stream(102, 2, "UK: ARENA SPRTS 1 FHD", "2", null),
        Stream(103, 3, "UK: KITE KIDZ", "1", null),
        Stream(201, 201, "FR: CINE PLUS", "3", null),
        Stream(301, 301, "AR: NEWS 24", "4", null),
    )

    /**
     * Runs on the server's thread before a catch-up listing is sent: a test can hold it (a slow provider) until it has
     * seen the app without it, and so waits no fixed time. See [Hold].
     */
    @Volatile var onCatchup: () -> Unit = {}

    /** Runs on the server's thread before a series' details (get_series_info) are sent: a test can hold them. */
    @Volatile var onSeriesInfo: () -> Unit = {}

    /** How long the channel list (get_live_streams) takes to arrive. Under 5 s: [close] waits that long at most. */
    var streamsDelayMs = 0L

    data class Stream(
        val id: Long,
        val num: Int,
        val name: String,
        val cat: String,
        val epgId: String?,
        val archiveDays: Int = 0,
        val logo: String = ""
    )

    /** Images served at /art/<name> (logos and posters for the store screenshots), by name. */
    var images: (String) -> ByteArray? = { null }

    /** M3U movie and series playlists, served at /vod.m3u and /series.m3u. */
    var vodM3u = ""
    var seriesM3u = ""

    /** Live streams that connect but then send next to nothing (a few bytes a second), never enough to play. */
    var streamsTrickle = false

    /**
     * Catch-up streams that do the same. Without it, and with no [catchupFile], the reply to a catch-up stream is not a
     * stream. Its load then fails a moment after it starts: too soon for a test of what shows during the load.
     */
    var catchupTrickles = false

    /** Films whose server answers "OK" with an empty file, as a provider does for a copy it no longer has. */
    var emptyFilms = false

    /** Films whose server does not answer at all, as one that first fetches the file from slow storage. */
    var silentFilms = false

    /** Live channels whose MPEG-TS address fails with a server error, while their HLS address answers. */
    var liveTsFails = false

    /** The account's connections: those it allows, and those open now (on every device). */
    @Volatile var maxConnections = 1

    @Volatile var activeConnections = 0

    /** The guide (xmltv.php) fails with a server error. */
    var guideFails = false

    /** The next this many guide downloads fail with a server error, as a provider does with too many connections. */
    val guideFailures = java.util.concurrent.atomic.AtomicInteger()

    /** The next this many guide downloads end just before the end of the packed file, with no error from the server. */
    val guideCuts = java.util.concurrent.atomic.AtomicInteger()

    /** Runs on the server's thread before the guide is sent (or refused: [guideFailures]): a test can count or hold the guide downloads. */
    @Volatile var onGuide: () -> Unit = {}

    /** Runs on the server's thread before the movie list (get_vod_streams) is sent: a test can hold it. */
    @Volatile var onMovies: () -> Unit = {}

    /** A panel that serves M3U playlists but refuses Xtream logins. */
    var loginsRefused = false

    /**
     * A catch-up stream's file (see fakeTs), which every catch-up address then gives. As the owner's provider does,
     * the provider's address only redirects to the file's own address, with a new key each time, and the file's address
     * gives any part of the file.
     */
    var catchupFile: ByteArray? = null

    /** The file of a catch-up stream, by its provider path: for streams that differ. */
    var catchupFileOf: (String) -> ByteArray? = { catchupFile }

    /** What a live channel's MPEG-TS address sends. */
    var liveFile: ByteArray? = null

    /**
     * The provider's address answers one request for each catch-up stream, and refuses a second one (401): as the
     * owner's provider does for a request that comes soon after another (one connection for each account).
     */
    var catchupOnce = false

    /** Whether catch-up channels have a listing; an empty one tells nothing of the provider's clock. */
    var catchupListed = true

    /** What the account's reply has after the user's part: `,"server_info":{…}`. */
    var serverInfo = ""

    /** The status that the server refuses a stream with, by its path ("/timeshift/…", "/live/…"); null: it does not refuse it. */
    @Volatile var refuses: (String) -> Int? = { null }

    /** The catch-up stream (its provider path) whose requests from inside its file fail (500). */
    @Volatile var catchupFailsInside: String? = null

    /** The catch-up requests, in order: "provider <path> from <byte>" and "file from <byte>". */
    val catchupAsked: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
    private val catchupKeys = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun catchupReply(request: RecordedRequest): MockResponse? {
        val url = request.requestUrl!!
        val path = url.encodedPath
        val file = when {
            path.startsWith("/timeshift/") -> path
            path == "/catchup-file" -> catchupKeys[url.queryParameter("key").orEmpty()]
            else -> null
        }?.let(catchupFileOf) ?: return null
        val from = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore("-")?.toInt() ?: 0
        return when {
            path.startsWith("/timeshift/") -> {
                catchupAsked += "provider $path from $from"
                val key = (catchupKeys.size + 1).toString()
                if (catchupOnce && catchupKeys.containsValue(path)) return MockResponse().setResponseCode(401)
                catchupKeys[key] = path
                MockResponse().setResponseCode(302).setHeader("Location", "/catchup-file?key=$key")
            }
            path == "/catchup-file" -> {
                catchupAsked += "file from $from"
                if (from > 0 && catchupKeys[url.queryParameter("key")] == catchupFailsInside) return MockResponse().setResponseCode(500)
                val range = request.getHeader("Range") != null
                MockResponse().setResponseCode(if (range) 206 else 200).setHeader("Content-Type", "video/mp2t")
                    .apply { if (range) setHeader("Content-Range", "bytes $from-${file.size - 1}/${file.size}") }
                    .setBody(Buffer().write(file, from, file.size - from))
            }
            else -> null
        }
    }

    /** A stream's reply set by the options above ([catchupFile], [streamsTrickle], [emptyFilms]...), or null for the usual one. */
    private fun streamReply(request: RecordedRequest): MockResponse? {
        val path = request.requestUrl!!.encodedPath
        val set = refuses(path)?.let { MockResponse().setResponseCode(it) } ?: catchupReply(request)
        if (set != null) return set
        val live = path.startsWith("/live/")
        if (catchupTrickles && path.startsWith("/timeshift/")) return trickle()
        if (!live && !path.startsWith("/movie/")) return null
        val file = liveFile
        return when {
            live && file != null -> MockResponse().setHeader("Content-Type", "video/mp2t").setBody(Buffer().write(file))
            streamsTrickle && live -> trickle()
            emptyFilms && !live -> MockResponse().setBody("")
            silentFilms && !live -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            liveTsFails && live && path.endsWith(".ts") -> MockResponse().setResponseCode(500)
            else -> null
        }
    }

    /** A reply of MPEG-TS sync bytes, 5 each second: the player takes it for a transport stream, waits for more, and gets no picture. */
    private fun trickle() = MockResponse().setBody(Buffer().write(ByteArray(10_000) { 0x47 }))
        .throttleBody(1, 200, java.util.concurrent.TimeUnit.MILLISECONDS)

    /** The address of an image served at /art/<name>. */
    fun art(name: String) = "${url}art/$name"

    /** A movie's poster address. */
    var moviePoster: (Long) -> String = { "http://img/$it.jpg" }

    /** A movie's rating in the list, by its id; null for none (as an M3U film has). */
    var movieRating: (Long) -> String? = { "7.5" }

    /** A series' cover address. */
    var seriesCover: (Long) -> String = { "http://img/s$it.jpg" }

    /** Every series' release date. */
    var seriesReleaseDate = "2012-06-26"

    /** When the provider last changed a series, in seconds: a new episode changes it. */
    var seriesModified: (Long) -> Long = { 1_690_000_000 + it }

    /** A movie's details (get_vod_info), by its id. */
    var movieInfo: (String) -> String = { id ->
        """{"info":{"plot":"A story.","cast":"Someone","genre":"Drama","releasedate":"2021-09-15","duration_secs":6000,""" +
            """"backdrop_path":["http://img/back.jpg"],"video":{"codec_name":"h264","width":1920,"height":1080},""" +
            """"audio":{"codec_name":"ac3","channels":6}},"movie_data":{"stream_id":$id,"container_extension":"mkv"}}"""
    }

    /** A series' details, seasons and episodes (get_series_info), by its id. */
    var seriesInfo: (String) -> String = {
        """{"seasons":[{"season_number":1,"name":"Series 1"},{"season_number":2,"name":"Series 2"}],
           "info":{"plot":"Anti-corruption.","genre":"Crime","episode_run_time":"60"},
           "episodes":{"1":[{"id":"9001","episode_num":1,"title":"Episode 1","container_extension":"mkv","season":1,"info":{"plot":"First.","air_date":"2014-06-26","duration_secs":3600}},
                            {"id":"9002","episode_num":2,"title":"Episode 2","container_extension":"mkv","season":1,"info":{"duration_secs":3500,"video":{"width":1280,"height":720}}}],
                       "2":[{"id":"9003","episode_num":1,"title":"Episode 1","container_extension":"mp4","season":2,"info":{"releasedate":"2014-07-03"}}]}}"""
    }

    /** A programme in the catch-up listing, with its times from now in hours, and whether the provider [kept] it. */
    class CatchupEntry(val title: String, val from: Double, val to: Double, val kept: Boolean = true, val about: String = "About $title")

    /** Catch-up listing for any channel: one too old to replay, one from yesterday, one not kept, one earlier today and one on now. */
    var catchupEntries = listOf(
        CatchupEntry("Long Ago", -24.0 * 10, -24.0 * 10 + 1),
        CatchupEntry("Yesterday Show", -26.0, -25.0),
        CatchupEntry("Not Kept", -4.0, -3.0, kept = false),
        CatchupEntry("Earlier Today", -2.0, -1.0),
        CatchupEntry("On Now", -0.5, 0.5),
        CatchupEntry("Later", 0.5, 1.5, kept = false)
    )

    /** [catchupEntries] as the provider sends them. Server time is UTC. */
    fun catchupListing(): String {
        val hour = 3_600_000L
        return catchupEntries.joinToString(",", """{"epg_listings":[""", "]}") {
            val start = now + (it.from * hour).toLong()
            val stop = now + (it.to * hour).toLong()
            val local = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(start))
            val b64 = { s: String -> java.util.Base64.getEncoder().encodeToString(s.toByteArray()) }
            """{"title":"${b64(it.title)}","description":"${b64(it.about)}","start":"$local",""" +
                """"start_timestamp":"${start / 1000}","stop_timestamp":"${stop / 1000}","has_archive":${if (it.kept) 1 else 0}}"""
        }
    }

    var movieCategories = listOf("10" to "UK | MOVIES", "11" to "FR | FILMS", "12" to "ACTION")

    /** Movies: id to (raw name, category id, added epoch seconds). */
    var movies = listOf(
        Triple(501L, "EN - Dune (2021)", "10"),
        Triple(502L, "|UK| Paddington 2 (2017)", "10"),
        Triple(601L, "FR - Amélie (2001)", "11"),
        Triple(701L, "Heat (1995)", "12"),
    )

    var seriesCategories = listOf("20" to "UK | DRAMA", "21" to "FR | SERIES")

    var series = listOf(Triple(77L, "UK - Line of Duty", "20"), Triple(78L, "FR - Lupin", "21"))

    val requests: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()

    /** An iptv-org style playlist, grouped by country. */
    var m3u = """
        #EXTM3U
        #EXTINF:-1 tvg-id="ChannelOne.uk@SD" tvg-logo="http://logo/one.png" group-title="United Kingdom",Channel One
        http://stream.example/one.m3u8
        #EXTINF:-1 tvg-id="KiteKids.uk@HD" group-title="United Kingdom" http-user-agent="Agent/2",Kite Kids (720p)
        http://stream.example/kite.m3u8
        #EXTINF:-1 tvg-id="CinePlus.fr@SD" group-title="France",Ciné+
        http://stream.example/cine.m3u8
        #EXTINF:-1 group-title="International",World News
        http://stream.example/world.m3u8
    """.trimIndent()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val url = request.requestUrl!!
        requests += url.encodedPath + "?" + (url.queryParameter("action") ?: "")
        streamReply(request)?.let { return it }
        val early = when {
            url.encodedPath == "/free.m3u" -> MockResponse().setBody(m3u)
            url.encodedPath == "/not-a-playlist" -> MockResponse().setBody("<html>hello</html>")
            url.encodedPath == "/vod.m3u" -> MockResponse().setBody(vodM3u)
            url.encodedPath == "/series.m3u" -> MockResponse().setBody(seriesM3u)
            loginsRefused && url.encodedPath.endsWith("player_api.php") -> MockResponse().setResponseCode(403)
            url.encodedPath.startsWith("/art/") ->
                images(url.encodedPath.removePrefix("/art/"))?.let { MockResponse().setBody(Buffer().write(it)) }
                    ?: MockResponse().setResponseCode(404)
            url.queryParameter("password") != "secret" -> MockResponse().setBody("""{"user_info":{"auth":0}}""")
            else -> null
        }
        if (early != null) return early
        return when {
            guideFails && url.encodedPath.endsWith("xmltv.php") -> MockResponse().setResponseCode(500)
            url.encodedPath.endsWith("xmltv.php") -> {
                onGuide()
                // After onGuide: a test can count it as a download that started.
                if (guideFailures.getAndUpdate { maxOf(it - 1, 0) } > 0) return MockResponse().setResponseCode(500)
                // Like real servers: a version tag, and "not modified" when the guide asked for hasn't changed.
                val guide = xmltv()
                val tag = "\"${guide.hashCode()}\""
                if (request.getHeader("If-None-Match") == tag) {
                    MockResponse().setResponseCode(304)
                } else {
                    val packed = gzip(guide)
                    val cut = guideCuts.getAndUpdate { maxOf(it - 1, 0) } > 0
                    MockResponse().setHeader("ETag", tag).setBody(Buffer().write(packed, 0, if (cut) packed.size - 4 else packed.size))
                }
            }
            url.encodedPath.endsWith("get.php") -> MockResponse().setBody(m3u)
            url.queryParameter("action") == null -> MockResponse().setBody(
                """{"user_info":{"auth":1,"status":"Active","exp_date":"1900000000","max_connections":"$maxConnections",""" +
                    """"active_cons":$activeConnections}$serverInfo}""",
            )
            url.queryParameter("action") == "get_live_categories" ->
                MockResponse().setBody(
                    categories.joinToString(",", "[", "]") { (id, name) ->
                        """{"category_id":"$id","category_name":"$name"}"""
                    }
                )
            url.queryParameter("action") == "get_live_streams" -> {
                val cat = url.queryParameter("category_id")
                val list = streams.filter { cat == null || it.cat == cat }
                MockResponse().setBody(
                    list.joinToString(",", "[", "]") {
                        """{"num":${it.num},"name":"${it.name}","stream_id":${it.id},"category_id":"${it.cat}",""" +
                            """"stream_icon":"${it.logo}","epg_channel_id":${it.epgId?.let { e -> "\"$e\"" } ?: "null"},""" +
                            """"tv_archive":${if (it.archiveDays > 0) 1 else 0},"tv_archive_duration":"${it.archiveDays}"}"""
                    },
                ).setBodyDelay(streamsDelayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            url.queryParameter("action") == "get_simple_data_table" ->
                catchupListingReply()
            else -> vodResponse(url) ?: MockResponse().setResponseCode(404)
        }
    }

    /** Movie and series endpoints. */
    private fun vodResponse(url: okhttp3.HttpUrl): MockResponse? = when (url.queryParameter("action")) {
        "get_vod_categories" -> categoryList(movieCategories)
        "get_series_categories" -> categoryList(seriesCategories)
        "get_vod_streams" -> {
            onMovies()
            val cat = url.queryParameter("category_id")
            MockResponse().setBody(
                movies.filter { cat == null || it.third == cat }.withIndex().joinToString(",", "[", "]") { (i, m) ->
                    """{"num":${i + 1},"name":"${m.second}","stream_id":${m.first},"category_id":"${m.third}",""" +
                        """"stream_icon":"${moviePoster(
                            m.first
                        )}",${movieRating(m.first)?.let { "\"rating\":\"$it\"," }.orEmpty()}""" +
                        """"added":"${1_700_000_000 + m.first}","container_extension":"mkv"}"""
                }
            )
        }
        "get_series" -> {
            val cat = url.queryParameter("category_id")
            MockResponse().setBody(
                series.filter { cat == null || it.third == cat }.withIndex().joinToString(",", "[", "]") { (i, s) ->
                    """{"num":${i + 1},"name":"${s.second}","series_id":${s.first},"category_id":"${s.third}",""" +
                        """"cover":"${seriesCover(
                            s.first
                        )}","releaseDate":"$seriesReleaseDate","last_modified":"${seriesModified(s.first)}"}"""
                }
            )
        }
        "get_vod_info" -> MockResponse().setBody(movieInfo(url.queryParameter("vod_id")!!))
        "get_series_info" -> seriesInfoReply(url.queryParameter("series_id")!!)
        else -> null
    }

    /** A catch-up listing, once the test lets it go ([onCatchup]). */
    private fun catchupListingReply(): MockResponse {
        onCatchup()
        return MockResponse().setBody(if (catchupListed) catchupListing() else """{"epg_listings":[]}""")
    }

    /** A series' details, once the test lets them go ([onSeriesInfo]). */
    private fun seriesInfoReply(id: String): MockResponse {
        onSeriesInfo()
        return MockResponse().setBody(seriesInfo(id))
    }

    private fun categoryList(list: List<Pair<String, String>>) =
        MockResponse().setBody(list.joinToString(",", "[", "]") { (id, name) -> """{"category_id":"$id","category_name":"$name"}""" })

    // Thread-safe, unlike SimpleDateFormat: the server makes the guides of two downloads at the same time, and a shared
    // SimpleDateFormat gave some programmes wrong times (GuideImportTest failed on CI so, 2026-12-14).
    private val fmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z", Locale.US).withZone(ZoneOffset.UTC)
    private fun t(offsetMin: Int) = fmt.format(Instant.ofEpochMilli(now + offsetMin * 60_000L))

    /** Guide channels (id to name); each has a programme on now and one next. */
    var guideChannels = listOf(
        "one.uk" to "Channel One",
        "arena1.uk" to "Arena Sports 1 HD",
        "kite.uk" to "Kite Kids",
        "cine.fr" to "Ciné+"
    )

    /** Guide channel id to the inside of its "now" programme, replacing "Now on <id>" (e.g. a series episode). */
    var nowProgramme = mapOf<String, String>()

    /** Guide channel id to the title of its "next" programme, replacing "Next on <id>". */
    var nextTitle = mapOf<String, String>()

    /** Guide channel id to minutes its programmes are moved by (else every channel's start at the same times). */
    var guideShiftMin = mapOf<String, Int>()

    /** Hours of programmes after the next one: "Later 1 on <id>", "Later 2 on <id>"…, an hour each (a full guide). */
    var laterHours = 0

    /** The title of a guide channel's programme so many hours after the next one (see [laterHours]). */
    var laterTitle: (String, Int) -> String = { id, hours -> "Later $hours on $id" }

    /** Each channel followed by its programmes, as some joined-up guides are (against the XMLTV format). */
    var interleavedGuide = false

    fun xmltv(): String = buildString {
        append("<?xml version=\"1.0\"?><tv>")
        fun channel(id: String, name: String) = append("<channel id=\"$id\"><display-name>$name</display-name></channel>")
        fun programmes(id: String) {
            val shift = guideShiftMin[id] ?: 0
            fun at(offsetMin: Int) = t(offsetMin + shift)
            append(
                "<programme start=\"${at(-30)}\" stop=\"${at(30)}\" channel=\"$id\">" +
                    "${nowProgramme[id] ?: "<title>Now on $id</title><desc>About $id</desc>"}</programme>"
            )
            append(
                "<programme start=\"${at(
                    30
                )}\" stop=\"${at(90)}\" channel=\"$id\"><title>${nextTitle[id] ?: "Next on $id"}</title></programme>"
            )
            for (k in 1..laterHours) {
                append(
                    "<programme start=\"${at(
                        30 + 60 * k
                    )}\" stop=\"${at(90 + 60 * k)}\" channel=\"$id\"><title>${laterTitle(id, k)}</title></programme>"
                )
            }
        }
        if (interleavedGuide) {
            for ((id, name) in guideChannels) {
                channel(id, name)
                programmes(id)
            }
        } else {
            for ((id, name) in guideChannels) channel(id, name)
            for ((id, _) in guideChannels) programmes(id)
        }
        append("</tv>")
    }

    private fun gzip(text: String): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
    }.toByteArray()

    private val holds = java.util.concurrent.CopyOnWriteArrayList<Hold>()

    /** A hold for one of this server's replies (`onCatchup = hold::untilReleased`). [close] lets go of those still held. */
    fun hold() = Hold().also { holds += it }

    fun close() {
        // A test that failed before it let a reply go: the server's thread must not keep the shutdown waiting.
        holds.forEach { it.release() }
        server.shutdown()
    }
}
