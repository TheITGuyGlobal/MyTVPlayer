package com.biskyt.mytvplayer.core.xtream

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Login details for one Xtream Codes account. [server] is the base URL, e.g. `http://example.tv:8080`. */
data class XtreamCredentials(val server: String, val username: String, val password: String) {
    val base: String = server.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }
}

data class XtreamAccount(
    val active: Boolean,
    val expiresAtEpochSec: Long?,
    val maxConnections: Int?,
    /** The streams open on the account now, on every device (the panel's `active_cons`). */
    val activeConnections: Int? = null,
    /** The provider's clock offset from UTC, which its catch-up addresses use; null when it does not give its time. */
    val clockOffsetMs: Long? = null
)

data class XtreamCategory(val id: String, val name: String)

data class XtreamLiveStream(
    val streamId: Long,
    val number: Int,
    val name: String,
    val categoryId: String,
    val logoUrl: String?,
    val epgChannelId: String?,
    val archiveDays: Int,
    /** A radio station: the panel lists it with `stream_type` `radio_streams`. */
    val radio: Boolean = false,
)

// Xtream panels are inconsistent about types: numbers often arrive as strings, empty strings or null.
// These helpers read whatever is there and fall back quietly.

internal fun JsonObject.str(key: String): String? = when (val v = this[key]) {
    null, JsonNull -> null
    is JsonPrimitive -> v.content.takeIf { it.isNotBlank() && it != "null" }
    else -> null
}

/**
 * A picture's address, without spaces around it: a few addresses of the owner's provider start with one (2026-12-23),
 * and the picture does not load with it.
 */
internal fun JsonObject.address(key: String): String? = str(key)?.trim()

internal fun JsonObject.long(key: String): Long? = str(key)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

internal fun JsonObject.int(key: String): Int? = long(key)?.toInt()

internal fun JsonObject.bool(key: String): Boolean = when (str(key)?.lowercase()) {
    "1", "true", "active" -> true
    else -> false
}

internal fun JsonElement.toCategory(): XtreamCategory? {
    val o = this as? JsonObject ?: return null
    val id = o.str("category_id") ?: return null
    return XtreamCategory(id, o.str("category_name") ?: id)
}

internal fun JsonElement.toLiveStream(): XtreamLiveStream? {
    val o = this as? JsonObject ?: return null
    val id = o.long("stream_id") ?: return null
    val number = o.int("num") ?: 0
    return XtreamLiveStream(
        streamId = id,
        number = number,
        // None: its number as the list shows it (or its id), which needs no translating.
        name = o.str("name")?.trim() ?: "#${number.takeIf { it > 0 } ?: id}",
        categoryId = o.str("category_id") ?: "",
        logoUrl = o.address("stream_icon"),
        epgChannelId = o.str("epg_channel_id"),
        archiveDays = archiveDays(o),
        radio = o.str("stream_type") == "radio_streams"
    )
}

/**
 * How many days of catch-up a channel keeps: 0 without. Some panels mark a channel as having it without saying for how
 * long: it's then taken as a week (the catch-up page lists only what the provider actually kept).
 */
private fun archiveDays(o: JsonObject): Int {
    if (!o.bool("tv_archive")) return 0
    return o.int("tv_archive_duration")?.takeIf { it > 0 } ?: DEFAULT_ARCHIVE_DAYS
}

/** Catch-up days when a provider turns catch-up on without saying for how long. */
internal const val DEFAULT_ARCHIVE_DAYS = 7

internal fun JsonElement.toAccount(): XtreamAccount? {
    val info = (this as? JsonObject)?.get("user_info") as? JsonObject ?: return null
    return XtreamAccount(
        active = info.str("auth") == "1" && (info.str("status")?.equals("Active", ignoreCase = true) ?: true),
        expiresAtEpochSec = info.long("exp_date"),
        maxConnections = info.int("max_connections"),
        activeConnections = info.int("active_cons"),
        clockOffsetMs = (this["server_info"] as? JsonObject)?.clockOffset()
    )
}

/** The local time beside the epoch one, to the nearest quarter of an hour: the two can be a second apart. */
private fun JsonObject.clockOffset(): Long? {
    val local = str("time_now")?.let(::serverLocalMs) ?: return null
    val epoch = long("timestamp_now")?.times(1000) ?: return null
    // No place on earth is further from UTC: such a server's times are wrong.
    return (Math.round((local - epoch) / QUARTER_HOUR_MS) * QUARTER_HOUR_MS.toLong()).takeIf { it in -MOST_OFFSET_MS..MOST_OFFSET_MS }
}

private const val MOST_OFFSET_MS = 14 * 3_600_000L

private const val QUARTER_HOUR_MS = 900_000.0
