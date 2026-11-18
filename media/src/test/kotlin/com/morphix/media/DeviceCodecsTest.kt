package com.morphix.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DeviceCodecsTest {

    @Test
    fun `YouTube codec strings map to decoder mime types`() {
        assertEquals("video/avc", DeviceCodecs.decoderMime("avc1.640028"))
        assertEquals("video/avc", DeviceCodecs.decoderMime("avc3.4D401E"))
        assertEquals("video/hevc", DeviceCodecs.decoderMime("hev1.1.6.L93.B0"))
        assertEquals("video/vp9", DeviceCodecs.decoderMime("vp9"))
        assertEquals("video/vp9", DeviceCodecs.decoderMime("vp09.00.10.08"))
        assertEquals("video/av01", DeviceCodecs.decoderMime("av01.0.05M.08"))
        assertEquals("audio/mp4a-latm", DeviceCodecs.decoderMime("mp4a.40.2"))
        assertEquals("audio/opus", DeviceCodecs.decoderMime("opus"))
    }

    @Test
    fun `an unknown codec is not blocked`() {
        assertNull(DeviceCodecs.decoderMime(null))
        assertNull(DeviceCodecs.decoderMime("something-new"))
    }
}
