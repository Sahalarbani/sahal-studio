package com.sahalarbani.sahalstudio

import com.sahalarbani.sahalstudio.server.JobProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

class JobProtocolTest {
    private val scene = "<!doctype html><script>window.renderFrame=t=>{};</script>"

    @Test fun tokenWajibDanKonstan() {
        val token = "abc123"
        assertTrue(JobProtocol.authorized(mapOf("authorization" to "Bearer abc123"), token))
        assertTrue(JobProtocol.authorized(mapOf("x-token" to "abc123"), token))
        assertFalse(JobProtocol.authorized(mapOf("authorization" to "Bearer abc124"), token))
        assertFalse(JobProtocol.authorized(emptyMap(), token))
        assertFalse(JobProtocol.authorized(mapOf("x-token" to "abc123"), ""))
    }

    @Test fun kepalaPermintaan() {
        val head = JobProtocol.parseHead(
            "POST /job?x=1 HTTP/1.1\r\nContent-Type: application/json\r\nX-Token: t\r\n\r\n")
        assertEquals("POST", head.method)
        assertEquals("/job", head.path)
        assertEquals("application/json", head.headers["content-type"])
        assertEquals("t", head.headers["x-token"])
    }

    @Test fun jobJsonDenganAudio() {
        val audio64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val body = """{"name":"Video 1!","sceneHtml":${'"'}${scene.replace("\"", "\\\"")}${'"'},
            "audioBase64":"$audio64","audioName":"suara.m4a","fps":24}"""
        val req = JobProtocol.parseJsonJob(body.toByteArray())
        assertEquals("video-1", req.name)
        assertEquals(3, req.audio?.size)
        assertEquals("suara.m4a", req.audioName)
        assertNull(req.durationSec) // mengikuti durasi audio
        assertEquals(720, req.width)
    }

    @Test fun jobJsonTanpaRenderFrameDitolak() {
        try {
            JobProtocol.parseJsonJob("""{"sceneHtml":"<html></html>"}""".toByteArray())
            fail("harus ditolak")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("renderFrame"))
        }
    }

    @Test fun jobMultipart() {
        val boundary = "----batas123"
        val audio = byteArrayOf(9, 8, 7, 0, 1)
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"name\"\r\n\r\n" +
            "tes-multi\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"scene\"; " +
            "filename=\"adegan.html\"\r\nContent-Type: text/html\r\n\r\n" +
            scene + "\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"audio\"; " +
            "filename=\"suara.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n"
        val tail = "\r\n--$boundary--\r\n"
        val body = head.toByteArray() + audio + tail.toByteArray()
        val req = JobProtocol.parseMultipartJob(body,
            "multipart/form-data; boundary=$boundary")
        assertEquals("tes-multi", req.name)
        assertEquals(scene, String(req.sceneHtml))
        assertNotNull(req.audio)
        assertTrue(audio.contentEquals(req.audio!!))
        assertEquals("suara.m4a", req.audioName)
    }

    @Test fun namaDanEkstensiAman() {
        assertEquals("pekerjaan", JobProtocol.sanitizeName("../../"))
        assertEquals("a-b_c", JobProtocol.sanitizeName("A B_c"))
        assertEquals("m4a", JobProtocol.audioExtension("suara.M4A"))
        assertEquals("m4a", JobProtocol.audioExtension(null))
        assertEquals("mp3", JobProtocol.audioExtension("x/y.mp3"))
    }
}
