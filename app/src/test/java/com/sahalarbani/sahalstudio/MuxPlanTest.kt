package com.sahalarbani.sahalstudio

import com.sahalarbani.sahalstudio.render.MuxPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MuxPlanTest {
    private fun s(track: Int, ptsMs: Long) =
        MuxPlan.Sample(track, ptsMs * 1000, 100)

    @Test fun primingNegatifDilewatiBukanDigeser() {
        assertFalse(MuxPlan.keep(MuxPlan.Sample(1, -23_220, 100)))
        assertFalse(MuxPlan.keep(MuxPlan.Sample(1, 0, 0)))
        assertTrue(MuxPlan.keep(MuxPlan.Sample(1, 0, 100)))
        assertTrue(MuxPlan.keep(MuxPlan.Sample(1, 23_220, 100)))
    }

    @Test fun interleaveUrutPtsVideoDuluSaatSeri() {
        val video = listOf(s(0, 0), s(0, 42), s(0, 84))
        val audio = listOf(s(1, 0), s(1, 23), s(1, 46), s(1, 200))
        val out = MuxPlan.interleave(video, audio)
        assertEquals(listOf(0L, 0L, 23L, 42L, 46L, 84L, 200L),
            out.map { it.ptsUs / 1000 })
        assertEquals(0, out[0].track)
        assertEquals(1, out[1].track)
        // outro audio sesudah video habis tetap utuh di urutan terakhir
        assertEquals(200L, out.last().ptsUs / 1000)
    }

    @Test fun nextTrackPilihPtsTerdulu() {
        assertEquals(0, MuxPlan.nextTrack(0, 23_000))
        assertEquals(1, MuxPlan.nextTrack(42_000, 23_000))
        assertEquals(0, MuxPlan.nextTrack(0, 0))
        assertEquals(1, MuxPlan.nextTrack(null, 0))
        assertEquals(0, MuxPlan.nextTrack(0, null))
        assertEquals(-1, MuxPlan.nextTrack(null, null))
    }

    @Test fun durasiHasilMengikutiAudio() {
        // 100 sampel AAC 23,22ms: akhir = 99*23,22 + 23,22 = 2,322 dtk
        val audio = (0 until 100).map { MuxPlan.Sample(1, it * 23_220L, 100) }
        assertEquals(2.322, MuxPlan.resultDurationSec(audio), 0.001)
        assertEquals(0.0, MuxPlan.resultDurationSec(emptyList()), 0.0)
    }

    @Test fun mimeCopyKeMp4() {
        assertTrue(MuxPlan.canCopyToMp4("audio/mp4a-latm"))
        assertFalse(MuxPlan.canCopyToMp4("audio/opus"))
        assertFalse(MuxPlan.canCopyToMp4(null))
    }
}
