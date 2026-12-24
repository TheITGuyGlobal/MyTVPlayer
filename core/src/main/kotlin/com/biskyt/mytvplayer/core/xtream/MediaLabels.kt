package com.biskyt.mytvplayer.core.xtream

import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The picture and sound labels of a file, from a provider's details of it (the fields that ffprobe gives): "1080p",
 * "HDR10", "Dolby Digital 5.1". The film page shows them, and the series page for the episode with focus, as
 * MyPlexPlayer shows a Plex file's, with the same names (the owner, 2026-12-24: "Show the resolution in the same way
 * as MyPlexPlayer does"). The names are technical and are not translated.
 */
object MediaLabels {
    /** The labels for a file's [video] and [audio] details; none for what the provider does not give. */
    fun of(video: JsonObject?, audio: JsonObject?): List<String> = listOfNotNull(
        video?.let { PictureQuality.label(it.int("width"), it.int("height")) },
        video?.let(::range),
        audio?.let(::sound)
    )

    /** The picture's high dynamic range ("Dolby Vision", "HDR10", "HLG"), if any. */
    private fun range(video: JsonObject): String? = when {
        dolbyVision(video) -> "Dolby Vision"
        video.str("color_transfer") == "smpte2084" -> "HDR10"
        video.str("color_transfer") == "arib-std-b67" -> "HLG"
        else -> null
    }

    private fun dolbyVision(video: JsonObject) = video.str("codec_tag_string")?.lowercase(Locale.ROOT) in dolbyVisionTags ||
        (video["side_data_list"] as? JsonArray).orEmpty().any { (it as? JsonObject)?.str("side_data_type")?.contains("DOVI") == true }

    private val dolbyVisionTags = setOf("dvhe", "dvh1", "dvav", "dva1")

    /** "Dolby Digital 5.1", "Dolby Atmos 7.1", "AAC": the sound's format, with its channels when more than stereo. */
    private fun sound(audio: JsonObject): String? {
        val profile = audio.str("profile").orEmpty()
        val name = if (profile.contains("Atmos", ignoreCase = true)) "Dolby Atmos" else codecName(audio.str("codec_name"), profile)
        return name?.let { listOfNotNull(it, audio.int("channels")?.let(::layout)).joinToString(" ") }
    }

    private fun codecName(codec: String?, profile: String): String? = when (codec?.lowercase(Locale.ROOT)) {
        null, "" -> null
        "truehd" -> "TrueHD"
        "eac3" -> "Dolby Digital+"
        "ac3" -> "Dolby Digital"
        "dts", "dca" -> if (profile.contains("MA")) "DTS-HD MA" else "DTS"
        else -> codec.uppercase(Locale.ROOT)
    }

    /** "7.1", "5.1"; nothing for stereo or mono (words the app would have to translate, and the usual case). */
    private fun layout(channels: Int): String? = if (channels > 2) "${channels - 1}.1" else null
}
