package com.sahalarbani.sahalstudio

import com.sahalarbani.sahalstudio.render.RenderJob
import com.sahalarbani.sahalstudio.render.RenderResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderJobTest {
    @Test fun tesDesaSenja228Frame() {
        val job = RenderJob("tes-desa-senja.html")
        assertEquals(228, job.totalFrames)
        assertEquals(720, job.width); assertEquals(1280, job.height)
        assertEquals(0.0, job.frameTime(0), 0.0)
        assertTrue(job.frameTime(227) < 9.5)
        assertEquals("sahal-render-tes-desa-senja.mp4", job.outputName())
    }
    @Test fun fpsDariWaktuNyata() {
        val r = RenderResult("/x.mp4", 228, 9.5, 1000, 228)
        assertEquals(24.0, r.fps, 0.001)
    }
}
