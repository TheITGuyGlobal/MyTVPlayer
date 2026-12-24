package com.biskyt.mytvplayer.core.xtream

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Details as the owner's provider gives them for an episode's file (2026-12-24), and as ffprobe names other formats. */
class MediaLabelsTest {
    private fun obj(json: String) = Json.parseToJsonElement(json) as JsonObject

    private fun labels(video: String?, audio: String?) = MediaLabels.of(video?.let(::obj), audio?.let(::obj))

    @Test
    fun `a file's labels are its picture's size and its sound`() {
        // The two entries of one series: the English section's file, and the German section's.
        assertEquals(
            listOf("SD", "AAC"),
            labels("""{"codec_name":"h264","width":640,"height":360}""", """{"codec_name":"aac","channels":2}""")
        )
        assertEquals(
            listOf("1080p", "Dolby Digital 5.1"),
            labels(
                """{"codec_name":"h264","width":1920,"height":1080}""",
                """{"codec_name":"ac3","channels":6,"channel_layout":"5.1(side)"}"""
            )
        )
    }

    @Test
    fun `the sound has its usual name, with its channels when more than stereo`() {
        fun sound(audio: String) = labels(null, audio).single()
        assertEquals("Dolby Digital+ 5.1", sound("""{"codec_name":"eac3","channels":6}"""))
        assertEquals("Dolby Atmos 7.1", sound("""{"codec_name":"truehd","profile":"Dolby TrueHD + Dolby Atmos","channels":8}"""))
        assertEquals("Dolby Atmos 5.1", sound("""{"codec_name":"eac3","profile":"Dolby Digital Plus + Dolby Atmos","channels":"6"}"""))
        assertEquals("TrueHD 7.1", sound("""{"codec_name":"truehd","channels":8}"""))
        assertEquals("DTS-HD MA 5.1", sound("""{"codec_name":"dts","profile":"DTS-HD MA","channels":6}"""))
        assertEquals("DTS 5.1", sound("""{"codec_name":"dts","profile":"DTS","channels":6}"""))
        assertEquals("MP3", sound("""{"codec_name":"mp3","channels":1}"""))
        assertEquals("AAC", sound("""{"codec_name":"aac"}"""))
    }

    @Test
    fun `a picture with a high dynamic range says which`() {
        val size = """"width":3840,"height":2160"""
        assertEquals(listOf("4K", "HDR10"), labels("""{$size,"color_transfer":"smpte2084"}""", null))
        assertEquals(listOf("4K", "HLG"), labels("""{$size,"color_transfer":"arib-std-b67"}""", null))
        assertEquals(listOf("4K", "Dolby Vision"), labels("""{$size,"codec_tag_string":"dvhe","color_transfer":"smpte2084"}""", null))
        assertEquals(
            listOf("4K", "Dolby Vision"),
            labels("""{$size,"side_data_list":[{"side_data_type":"DOVI configuration record","dv_profile":8}]}""", null)
        )
        assertEquals(listOf("4K"), labels("""{$size,"color_transfer":"bt709","codec_tag_string":"hev1"}""", null))
    }

    @Test
    fun `what the provider does not give has no label`() {
        assertEquals(emptyList<String>(), labels(null, null))
        assertEquals(emptyList<String>(), labels("{}", "{}"))
        assertEquals(listOf("720p"), labels("""{"width":1280,"height":720}""", """{"codec_name":""}"""))
        assertEquals(listOf("AAC"), labels("""{"codec_name":"h264"}""", """{"codec_name":"aac","channels":2}"""))
    }
}
