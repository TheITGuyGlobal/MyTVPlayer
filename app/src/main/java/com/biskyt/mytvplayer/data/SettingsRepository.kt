package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.biskyt.mytvplayer.USER_AGENT
import com.biskyt.mytvplayer.core.net.HomeNetwork
import com.biskyt.mytvplayer.core.player.SubtitleMode
import com.biskyt.mytvplayer.core.ui.AccentPalette
import com.biskyt.mytvplayer.core.ui.BackdropLevel
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class BufferSize { SMALL, NORMAL, LARGE }

/**
 * Where radio stations go (the owner, 2026-11-23): in Live TV, as before (the default); in a Radio section of their
 * own, and out of Live TV; or out of Live TV, with no Radio section.
 */
enum class RadioMode { INCLUDE, SECTION, HIDE }

enum class StreamFormat { TS, HLS }

/**
 * How the app names itself to the servers of streams and downloaded films and episodes (the owner, 2026-12-29: some
 * seemed to start much slower with the app's own name than with VLC's; not measured). [value] is the User-Agent sent.
 */
enum class StreamAgent(val value: String) {
    APP(USER_AGENT),
    VLC("VLC/3.0.20 LibVLC/3.0.20"),
    BROWSER("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36")
}

/**
 * The screens' layout (the owner, 2026-11-25): found from the device (the default), or the TV's or the phone's whatever
 * the device is (see FormFactor).
 */
enum class LayoutMode { AUTO, TV, TOUCH }

/** Where a picture lower than the screen goes, on a phone or a tablet (the owner, 2026-12-29): the middle, or the top edge. */
enum class PicturePlace { MIDDLE, TOP }

/**
 * The app that plays YouTube trailers (the owner, 2026-12-23): whichever the system offers (the default: any app that
 * opens YouTube addresses, and the system asks when there are several), or one named here (see TrailerApps).
 */
enum class TrailerApp { SYSTEM, YOUTUBE, SMARTTUBE, SMARTTUBE_BETA }

/** Serializable for backups (see BackupRepository). */
@Serializable
data class Settings(
    val activePlaylistId: Long = 0,
    val skipBackSec: Int = 10,
    val skipForwardSec: Int = 30,
    val audioPassthrough: Boolean = true,
    /** Decoded AAC surround sound is sent as Dolby Digital 5.1 (with passthrough on; see DolbyDigitalSink). */
    val surroundAsDolby: Boolean = false,
    /** The screen's refresh rate follows the video's frame rate (see MatchFrameRate); off by default (the owner, 2026-12-03). */
    val matchFrameRate: Boolean = false,
    /** The user's TMDB key (v3 key or v4 token); blank: TMDB is off. In backups, but not synced between TVs. */
    val tmdbKey: String = "",
    val subtitleMode: SubtitleMode = SubtitleMode.FORCED_ONLY,
    /** Empty means "follow the TV's system language". */
    val subtitleLanguage: String = "",
    val bufferSize: BufferSize = BufferSize.NORMAL,
    val streamFormat: StreamFormat = StreamFormat.TS,
    val streamAgent: StreamAgent = StreamAgent.APP,
    val startOnLastChannel: Boolean = false,
    /** Up and down on the remote change channel while watching (else only the channel buttons do). */
    val zapWithUpDown: Boolean = false,
    /** While watching, channel up goes to the next channel in the list, not the one before it (issue 110). */
    val reverseChannels: Boolean = false,
    /** Films and episodes play in another app, unless a proxy is in use (issue 110; see VodPlayerViewModel). */
    val externalPlayer: Boolean = false,
    val radio: RadioMode = RadioMode.INCLUDE,
    val layout: LayoutMode = LayoutMode.AUTO,
    val picturePlace: PicturePlace = PicturePlace.MIDDLE,
    val trailerApp: TrailerApp = TrailerApp.SYSTEM,
    /** When this device uses the playlists' proxies, and its home network for [ProxyUse.HOME] (see ProxyChoice). */
    val proxyUse: ProxyUse = ProxyUse.ALWAYS,
    val homeNetwork: HomeNetwork? = null,
    val lastChannelId: Long = 0,
    val accent: Int = AccentPalette.DEFAULT,
    val largeText: Boolean = false,
    /**
     * On a touch screen, the system bars hidden on every screen, not only while watching (the owner, 2026-11-28: off by
     * default).
     */
    val fullScreen: Boolean = false,
    /** How bright the browsing screens' background is (see BackdropLevel and AmbientBackground). */
    val backdropLevel: Int = BackdropLevel.DEFAULT,
    /** Show in the top bar whether Android reports a VPN (see VpnMonitor). */
    val warnVpn: Boolean = false,
    /** With [warnVpn]: no warning while the active playlist's proxy is in use (the owner, 2026-12-28; see ProxyChoice). */
    val warnVpnOnlyWithoutProxy: Boolean = false,
    /** With [warnVpn]: also show the public IP address (see ExternalIp). It asks ipinfo.io, so it is off by default. */
    val showExternalIp: Boolean = false,
    /**
     * Show whether the active playlist's proxy works, and its address (see ProxyMonitor). It asks ipinfo.io, so it is off
     * by default.
     */
    val warnProxy: Boolean = false,
    /** Download in the options of films and episodes (see Downloads); off by default (the owner, 2026-11-22). */
    val downloads: Boolean = false,
    /** Writes what the app does to a file that the user can send (see DebugLog); off by default (the owner, 2026-12-31). */
    val debugLogs: Boolean = false,
    /** Continue watching and the favourite channels on the TV's home screen (see LauncherSync), the owner 2026-11-14. */
    val launcherRows: Boolean = false,
    /** The row of new episodes on Home (see NewEpisodesCheck): shown, its most series, and when one goes (days; 0: never). */
    val newEpisodes: Boolean = true,
    val newEpisodesMost: Int = 20,
    val newEpisodesDays: Int = 0,
    /** A finished series in the watch list comes back to "Continue watching" with its next new episode. */
    val newEpisodesCarryOn: Boolean = true,
    /** Parental controls: leave restricted categories out of these (see ParentalRepository). */
    val hideRestrictedRecent: Boolean = true,
    val hideRestrictedCarryOn: Boolean = true,
    val hideRestrictedSearch: Boolean = true,
    /** The parental controls PIN, salted and hashed (see Pin); empty when none is set. */
    val pinHash: String = ""
) {
    val effectiveSubtitleLanguage: String get() = subtitleLanguage.ifEmpty { Locale.getDefault().language }
}

internal val Context.dataStore by preferencesDataStore("settings")

class SettingsRepository(private val context: Context) {
    private object K {
        val activePlaylist = longPreferencesKey("active_playlist")
        val skipBack = intPreferencesKey("skip_back")
        val skipForward = intPreferencesKey("skip_forward")
        val passthrough = booleanPreferencesKey("audio_passthrough")
        val surroundAsDolby = booleanPreferencesKey("surround_as_dolby")
        val matchFrameRate = booleanPreferencesKey("match_frame_rate")
        val tmdbKey = stringPreferencesKey("tmdb_key")
        val aacUnchanged = booleanPreferencesKey("aac_unchanged")
        val aacInApp = booleanPreferencesKey("aac_in_app")
        val subtitleMode = stringPreferencesKey("subtitle_mode")
        val subtitleLang = stringPreferencesKey("subtitle_lang")
        val buffer = stringPreferencesKey("buffer")
        val radio = stringPreferencesKey("radio")
        val layout = stringPreferencesKey("layout")
        val picturePlace = stringPreferencesKey("picture_place")
        val trailerApp = stringPreferencesKey("trailer_app")
        val proxyUse = stringPreferencesKey("proxy_use")
        val homeNetwork = stringPreferencesKey("home_network")
        val format = stringPreferencesKey("stream_format")
        val agent = stringPreferencesKey("stream_agent")
        val startLast = booleanPreferencesKey("start_last")
        val zapUpDown = booleanPreferencesKey("zap_up_down")
        val reverseChannels = booleanPreferencesKey("reverse_channels")
        val externalPlayer = booleanPreferencesKey("external_player")
        val lastChannel = longPreferencesKey("last_channel")
        val accent = intPreferencesKey("accent")
        val largeText = booleanPreferencesKey("large_text")
        val fullScreen = booleanPreferencesKey("full_screen")
        val backdrop = intPreferencesKey("backdrop_level")
        val warnVpn = booleanPreferencesKey("warn_vpn")
        val warnVpnNoProxy = booleanPreferencesKey("warn_vpn_only_without_proxy")
        val warnProxy = booleanPreferencesKey("warn_proxy")
        val downloads = booleanPreferencesKey("downloads")
        val debugLogs = booleanPreferencesKey("debug_logs")
        val launcherRows = booleanPreferencesKey("launcher_rows")
        val newEpisodes = booleanPreferencesKey("new_episodes")
        val newEpisodesMost = intPreferencesKey("new_episodes_most")
        val newEpisodesDays = intPreferencesKey("new_episodes_days")
        val newEpisodesCarryOn = booleanPreferencesKey("new_episodes_carry_on")
        val newEpisodesSince = longPreferencesKey("new_episodes_since")
        val showIp = booleanPreferencesKey("show_external_ip")
        val hideRecent = booleanPreferencesKey("restricted_hide_recent")
        val hideCarryOn = booleanPreferencesKey("restricted_hide_carry_on")
        val hideSearch = booleanPreferencesKey("restricted_hide_search")
        val pinHash = stringPreferencesKey("pin_hash")
        val regroupedBy = intPreferencesKey("categories_regrouped_by")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { it.toSettings() }.distinctUntilChanged()

    suspend fun current(): Settings = settings.first()

    /** The playlist in use; 0 (none yet) is skipped so screens never query for it. */
    val activePlaylistId: Flow<Long> = settings.map { it.activePlaylistId }.filter { it != 0L }.distinctUntilChanged()

    /**
     * The live stream format that worked for [playlistId]'s provider when the one set didn't (see PlayerViewModel);
     * null when there's none. One short value per provider, forgotten when the setting is changed (see [setStreamFormat]).
     */
    suspend fun streamFormatFor(playlistId: Long): StreamFormat? =
        enumOrNull<StreamFormat>(context.dataStore.data.first()[formatKey(playlistId)])

    suspend fun rememberStreamFormat(playlistId: Long, format: StreamFormat) {
        context.dataStore.edit { it[formatKey(playlistId)] = format.name }
    }

    /** Choosing a format starts afresh: what each provider fell back to is forgotten. */
    suspend fun setStreamFormat(format: StreamFormat) {
        context.dataStore.edit { prefs ->
            prefs[K.format] = format.name
            prefs.asMap().keys.filter { it.name.startsWith(FORMAT_FOR) }.forEach { prefs.remove(it) }
        }
    }

    /**
     * What to add to [playlistId]'s provider's clock in catch-up, in ms, as the app found it on this device (see
     * CatchupClock); 0 when nothing.
     */
    suspend fun catchupShift(playlistId: Long): Long = context.dataStore.data.first()[catchupKey(playlistId)] ?: 0

    suspend fun rememberCatchupShift(playlistId: Long, ms: Long) {
        context.dataStore.edit { it[catchupKey(playlistId)] = ms }
    }

    /** Forgets what the app found out about [playlistId]'s provider: it can be another provider now. */
    suspend fun forgetProvider(playlistId: Long) {
        context.dataStore.edit {
            it.remove(formatKey(playlistId))
            it.remove(catchupKey(playlistId))
        }
    }

    /** The version of the app that last grouped the saved categories (see AppContainer.regroupCategories); 0: none yet. */
    suspend fun regroupedBy(): Int = context.dataStore.data.first()[K.regroupedBy] ?: 0

    suspend fun setRegroupedBy(versionCode: Int) {
        context.dataStore.edit { it[K.regroupedBy] = versionCode }
    }

    /**
     * From when an episode counts as new (the owner, 2026-12-31): the day when this device got the version that shows new
     * episodes. Noted once, at the first call, as the app starts.
     */
    suspend fun newEpisodesSince(): Long {
        var since = 0L
        // (Nothing is written when nothing changes.)
        context.dataStore.edit { prefs ->
            since = prefs[K.newEpisodesSince] ?: System.currentTimeMillis().also { prefs[K.newEpisodesSince] = it }
        }
        return since
    }

    /** The same for every playlist: a restored backup can give a playlist's id to another provider. */
    suspend fun forgetProviders() {
        context.dataStore.edit { prefs ->
            prefs.asMap().keys.filter {
                it.name.startsWith(FORMAT_FOR) || it.name.startsWith(CATCHUP_SHIFT_FOR)
            }.forEach { prefs.remove(it) }
        }
    }

    private fun formatKey(playlistId: Long) = stringPreferencesKey("$FORMAT_FOR$playlistId")

    private fun catchupKey(playlistId: Long) = longPreferencesKey("$CATCHUP_SHIFT_FOR$playlistId")

    /** The value saved for [key], or [default] when none is saved. */
    private fun <T> Preferences.valueOr(key: Preferences.Key<T>, default: T): T = this[key] ?: default

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        return Settings(
            activePlaylistId = valueOr(K.activePlaylist, d.activePlaylistId),
            skipBackSec = valueOr(K.skipBack, d.skipBackSec),
            skipForwardSec = valueOr(K.skipForward, d.skipForwardSec),
            audioPassthrough = valueOr(K.passthrough, d.audioPassthrough),
            surroundAsDolby = valueOr(K.surroundAsDolby, d.surroundAsDolby),
            matchFrameRate = valueOr(K.matchFrameRate, d.matchFrameRate),
            tmdbKey = valueOr(K.tmdbKey, d.tmdbKey),
            subtitleMode = enumOr(this[K.subtitleMode], d.subtitleMode),
            subtitleLanguage = valueOr(K.subtitleLang, d.subtitleLanguage),
            bufferSize = enumOr(this[K.buffer], d.bufferSize),
            radio = enumOr(this[K.radio], d.radio),
            layout = enumOr(this[K.layout], d.layout),
            picturePlace = enumOr(this[K.picturePlace], d.picturePlace),
            trailerApp = enumOr(this[K.trailerApp], d.trailerApp),
            proxyUse = enumOr(this[K.proxyUse], d.proxyUse),
            homeNetwork = this[K.homeNetwork]?.let { runCatching { Json.decodeFromString<HomeNetwork>(it) }.getOrNull() },
            streamFormat = enumOr(this[K.format], d.streamFormat),
            streamAgent = enumOr(this[K.agent], d.streamAgent),
            startOnLastChannel = valueOr(K.startLast, d.startOnLastChannel),
            zapWithUpDown = valueOr(K.zapUpDown, d.zapWithUpDown),
            reverseChannels = valueOr(K.reverseChannels, d.reverseChannels),
            externalPlayer = valueOr(K.externalPlayer, d.externalPlayer),
            lastChannelId = valueOr(K.lastChannel, d.lastChannelId),
            accent = valueOr(K.accent, d.accent),
            largeText = valueOr(K.largeText, d.largeText),
            fullScreen = valueOr(K.fullScreen, d.fullScreen),
            backdropLevel = BackdropLevel.valid(valueOr(K.backdrop, d.backdropLevel)),
            warnVpn = valueOr(K.warnVpn, d.warnVpn),
            warnVpnOnlyWithoutProxy = valueOr(K.warnVpnNoProxy, d.warnVpnOnlyWithoutProxy),
            warnProxy = valueOr(K.warnProxy, d.warnProxy),
            downloads = valueOr(K.downloads, d.downloads),
            debugLogs = valueOr(K.debugLogs, d.debugLogs),
            launcherRows = valueOr(K.launcherRows, d.launcherRows),
            newEpisodes = valueOr(K.newEpisodes, d.newEpisodes),
            newEpisodesMost = valueOr(K.newEpisodesMost, d.newEpisodesMost),
            newEpisodesDays = valueOr(K.newEpisodesDays, d.newEpisodesDays),
            newEpisodesCarryOn = valueOr(K.newEpisodesCarryOn, d.newEpisodesCarryOn),
            showExternalIp = valueOr(K.showIp, d.showExternalIp),
            hideRestrictedRecent = valueOr(K.hideRecent, d.hideRestrictedRecent),
            hideRestrictedCarryOn = valueOr(K.hideCarryOn, d.hideRestrictedCarryOn),
            hideRestrictedSearch = valueOr(K.hideSearch, d.hideRestrictedSearch),
            pinHash = valueOr(K.pinHash, d.pinHash),
        )
    }

    suspend fun update(transform: (Settings) -> Settings) {
        context.dataStore.edit { prefs ->
            val s = transform(prefs.toSettings())
            // Where Live TV opened, until 1.2.1 (it now opens on Favourites each time).
            prefs.remove(stringPreferencesKey("last_live_filter"))
            prefs[K.activePlaylist] = s.activePlaylistId
            prefs[K.skipBack] = s.skipBackSec
            prefs[K.skipForward] = s.skipForwardSec
            prefs[K.passthrough] = s.audioPassthrough
            prefs[K.surroundAsDolby] = s.surroundAsDolby
            prefs[K.matchFrameRate] = s.matchFrameRate
            prefs[K.tmdbKey] = s.tmdbKey
            // Test settings of 1.22.1 to 1.22.3, since removed: their stored values go at the next save.
            prefs.remove(K.aacInApp)
            prefs.remove(K.aacUnchanged)
            prefs[K.subtitleMode] = s.subtitleMode.name
            prefs[K.subtitleLang] = s.subtitleLanguage
            prefs[K.buffer] = s.bufferSize.name
            prefs[K.radio] = s.radio.name
            prefs[K.layout] = s.layout.name
            prefs[K.picturePlace] = s.picturePlace.name
            prefs[K.trailerApp] = s.trailerApp.name
            prefs[K.proxyUse] = s.proxyUse.name
            s.homeNetwork.let { if (it == null) prefs.remove(K.homeNetwork) else prefs[K.homeNetwork] = Json.encodeToString(it) }
            prefs[K.format] = s.streamFormat.name
            prefs[K.agent] = s.streamAgent.name
            prefs[K.startLast] = s.startOnLastChannel
            prefs[K.zapUpDown] = s.zapWithUpDown
            prefs[K.reverseChannels] = s.reverseChannels
            prefs[K.externalPlayer] = s.externalPlayer
            prefs[K.lastChannel] = s.lastChannelId
            prefs[K.accent] = s.accent
            prefs[K.largeText] = s.largeText
            prefs[K.fullScreen] = s.fullScreen
            prefs[K.backdrop] = s.backdropLevel
            prefs[K.warnVpn] = s.warnVpn
            prefs[K.warnVpnNoProxy] = s.warnVpnOnlyWithoutProxy
            prefs[K.warnProxy] = s.warnProxy
            prefs[K.downloads] = s.downloads
            prefs[K.debugLogs] = s.debugLogs
            prefs[K.launcherRows] = s.launcherRows
            prefs[K.newEpisodes] = s.newEpisodes
            prefs[K.newEpisodesMost] = s.newEpisodesMost
            prefs[K.newEpisodesDays] = s.newEpisodesDays
            prefs[K.newEpisodesCarryOn] = s.newEpisodesCarryOn
            prefs[K.showIp] = s.showExternalIp
            prefs[K.hideRecent] = s.hideRestrictedRecent
            prefs[K.hideCarryOn] = s.hideRestrictedCarryOn
            prefs[K.hideSearch] = s.hideRestrictedSearch
            prefs[K.pinHash] = s.pinHash
        }
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E = enumOrNull<E>(name) ?: default

    private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? = name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }

    private companion object {
        const val FORMAT_FOR = "stream_format_for_"
        const val CATCHUP_SHIFT_FOR = "catchup_shift_for_"
    }
}
