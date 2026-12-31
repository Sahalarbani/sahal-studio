package com.sahalarbani.sahalstudio.render

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

data class MuxResult(
    val durationSec: Double,
    val videoSamples: Int,
    val audioSamples: Int,
    val skippedPriming: Int,
    /** "copy" = audio disalin utuh tanpa re-encode; "transcode-aac" = diubah ke AAC dulu. */
    val mode: String
)

/**
 * Gabung trek video hasil encode + audio original utuh termasuk outro
 * (Bagian 6) dengan MediaMuxer.
 *
 * Jalur utama copy: sampel video dan audio disalin apa adanya
 * (AAC tanpa re-encode, kualitas dan outro persis original), disisip
 * urut PTS lewat [MuxPlan]. Sampel audio ber-PTS negatif (priming
 * AAC) dilewati, sisanya tidak digeser — lihat [MuxPlan].
 *
 * Bila trek audio tidak bisa disalin ke MP4 (mis. Opus/Vorbis, atau
 * muxer menolak formatnya saat addTrack), audio ditranscode sekali ke
 * AAC 128 kbps berkas sementara, lalu jalur copy yang sama dipakai.
 * Durasi hasil mengikuti audio; pemanggil merender video sepanjang
 * durasi audio ([probeDurationSec]) supaya gambar tidak habis duluan.
 */
object AudioMuxer {

    /** Durasi audio detik; 0.0 bila tidak terbaca. */
    fun probeDurationSec(file: File): Double {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/") && format.containsKey(MediaFormat.KEY_DURATION)) {
                    val us = format.getLong(MediaFormat.KEY_DURATION)
                    if (us > 0) return us / 1_000_000.0
                }
            }
        } catch (_: Exception) { /* coba retriever di bawah */ }
        finally { extractor.release() }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            ms / 1000.0
        } catch (_: Exception) { 0.0 }
        finally { retriever.release() }
    }

    fun mux(videoFile: File, audioFile: File, outFile: File,
            onLog: (String) -> Unit = {}): MuxResult {
        outFile.parentFile?.mkdirs()
        val mime = audioMime(audioFile)
            ?: error("audio tidak punya trek audio yang terbaca: ${audioFile.name}")
        if (MuxPlan.canCopyToMp4(mime)) {
            try {
                val r = copyMux(videoFile, audioFile, outFile, "copy")
                onLog("mux audio copy utuh ($mime): ${r.audioSamples} sampel audio, " +
                    "${r.skippedPriming} priming dilewati, durasi hasil " +
                    String.format("%.2f", r.durationSec) + " dtk")
                return r
            } catch (e: Exception) {
                // Muxer menolak format (mis. MP3 di sebagian perangkat):
                // jangan gagalkan pekerjaan, jatuh ke transcode AAC.
                onLog("mux copy gagal (${e.message}), transcode audio ke AAC")
                outFile.delete()
            }
        } else {
            onLog("audio $mime tidak bisa copy ke MP4, transcode ke AAC")
        }
        val tmpAudio = File(outFile.parentFile, outFile.name + ".audio-tmp.m4a")
        try {
            transcodeToAac(audioFile, tmpAudio)
            val r = copyMux(videoFile, tmpAudio, outFile, "transcode-aac")
            onLog("mux audio transcode-aac: ${r.audioSamples} sampel audio, " +
                "${r.skippedPriming} priming dilewati, durasi hasil " +
                String.format("%.2f", r.durationSec) + " dtk")
            return r
        } finally { tmpAudio.delete() }
    }

    private fun audioMime(file: File): String? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (mime != null && mime.startsWith("audio/")) return mime
            }
            return null
        } finally { extractor.release() }
    }

    private fun selectTrack(extractor: MediaExtractor, prefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith(prefix)) {
                extractor.selectTrack(i); return i
            }
        }
        return -1
    }

    /** Salin trek video + trek audio ke MP4 baru, interleave urut PTS. */
    private fun copyMux(videoFile: File, audioFile: File, outFile: File, mode: String): MuxResult {
        val vEx = MediaExtractor(); val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vEx.setDataSource(videoFile.absolutePath)
            aEx.setDataSource(audioFile.absolutePath)
            val vTrack = selectTrack(vEx, "video/")
            check(vTrack >= 0) { "berkas video tidak punya trek video" }
            val aTrack = selectTrack(aEx, "audio/")
            check(aTrack >= 0) { "berkas audio tidak punya trek audio" }
            if (outFile.exists()) outFile.delete()
            val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val vOut = m.addTrack(vEx.getTrackFormat(vTrack))
            val aOut = m.addTrack(aEx.getTrackFormat(aTrack))
            m.start()
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var videoSamples = 0; var audioSamples = 0; var skipped = 0
            val audioKeptPts = ArrayList<Long>()
            fun writeNext(extractor: MediaExtractor, outTrack: Int, isAudio: Boolean): Boolean {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) return false
                val sample = MuxPlan.Sample(outTrack, extractor.sampleTime, size)
                if (MuxPlan.keep(sample)) {
                    info.set(0, size, sample.ptsUs,
                        if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                            MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    buffer.position(0); buffer.limit(size)
                    m.writeSampleData(outTrack, buffer, info)
                    if (isAudio) { audioSamples++; audioKeptPts += sample.ptsUs }
                    else videoSamples++
                } else if (isAudio) skipped++ // priming PTS negatif
                extractor.advance()
                return true
            }
            while (true) {
                // sampleSize < 0 = EOS. PTS negatif dengan ukuran valid
                // adalah priming: tetap dipilih urutannya, lalu dilewati
                // oleh MuxPlan.keep di writeNext.
                val vNext = if (vEx.sampleSize < 0) null else vEx.sampleTime
                val aNext = if (aEx.sampleSize < 0) null else aEx.sampleTime
                when (MuxPlan.nextTrack(vNext, aNext)) {
                    0 -> if (!writeNext(vEx, vOut, false)) break
                    1 -> if (!writeNext(aEx, aOut, true)) break
                    else -> break
                }
            }
            m.stop()
            check(videoSamples > 0) { "tidak ada sampel video yang tertulis" }
            check(audioSamples > 0) { "tidak ada sampel audio yang tertulis" }
            val duration = MuxPlan.resultDurationSec(
                audioKeptPts.map { MuxPlan.Sample(aOut, it, 1) })
            return MuxResult(duration, videoSamples, audioSamples, skipped, mode)
        } catch (e: Exception) {
            outFile.delete()
            throw e
        } finally {
            try { muxer?.release() } catch (_: Exception) {}
            vEx.release(); aEx.release()
        }
    }

    /**
     * Transcode trek audio apa pun yang bisa didekode Android ke AAC
     * LC 128 kbps dalam wadah MP4 sementara. PTS PCM diteruskan apa
     * adanya; priming encoder yang ber-PTS negatif dilewati di tahap
     * copy sesudahnya oleh [MuxPlan.keep].
     */
    private fun transcodeToAac(audioFile: File, outFile: File) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(audioFile.absolutePath)
            val track = selectTrack(extractor, "audio/")
            check(track >= 0) { "berkas audio tidak punya trek audio" }
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)
                ?: error("MIME audio tidak diketahui")
            val dec = MediaCodec.createDecoderByType(mime); decoder = dec
            dec.configure(inFormat, null, null, 0); dec.start()
            if (outFile.exists()) outFile.delete()
            val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            var enc: MediaCodec? = null
            var muxTrack = -1; var muxStarted = false
            var inputDone = false; var decoderDone = false; var encoderDone = false
            val info = MediaCodec.BufferInfo()
            val timeoutUs = 10_000L
            // Kuras keluaran encoder ke muxer. Dipanggil juga saat menunggu
            // buffer masukan encoder, supaya pipa tidak macet (deadlock)
            // ketika buffer masukan habis tapi keluaran belum diambil.
            fun drainEncoder() {
                val e = enc ?: return
                val outInfo = MediaCodec.BufferInfo()
                var idx = e.dequeueOutputBuffer(outInfo, 0)
                while (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || idx >= 0) {
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxStarted) { "format encoder berubah dua kali" }
                        muxTrack = m.addTrack(e.outputFormat)
                        m.start(); muxStarted = true
                    } else {
                        val buf = e.getOutputBuffer(idx)
                        if (buf != null && outInfo.size > 0 && muxStarted &&
                            outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            buf.position(outInfo.offset)
                            buf.limit(outInfo.offset + outInfo.size)
                            m.writeSampleData(muxTrack, buf, outInfo)
                        }
                        val eos = outInfo.flags and
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        e.releaseOutputBuffer(idx, false)
                        if (eos) encoderDone = true
                    }
                    if (encoderDone) break
                    idx = e.dequeueOutputBuffer(outInfo, 0)
                }
            }
            while (!encoderDone) {
                if (!inputDone) {
                    val idx = dec.dequeueInputBuffer(timeoutUs)
                    if (idx >= 0) {
                        val buf = dec.getInputBuffer(idx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(idx, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(idx, 0, size,
                                extractor.sampleTime.coerceAtLeast(0), 0)
                            extractor.advance()
                        }
                    }
                }
                if (!decoderDone) {
                    val idx = dec.dequeueOutputBuffer(info, timeoutUs)
                    when {
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val out = dec.outputFormat
                            val rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val encFormat = MediaFormat.createAudioFormat(
                                MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
                            encFormat.setInteger(MediaFormat.KEY_AAC_PROFILE,
                                MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                            encFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                            val e = MediaCodec.createEncoderByType(
                                MediaFormat.MIMETYPE_AUDIO_AAC)
                            e.configure(encFormat, null, null,
                                MediaCodec.CONFIGURE_FLAG_ENCODE)
                            e.start(); enc = e; encoder = e
                        }
                        idx >= 0 -> {
                            val eos = info.flags and
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            val pcm = dec.getOutputBuffer(idx)
                            val e = enc
                            if (e != null && pcm != null && info.size > 0) {
                                var offset = info.offset
                                var remaining = info.size
                                while (remaining > 0) {
                                    val inIdx = e.dequeueInputBuffer(timeoutUs)
                                    if (inIdx < 0) { drainEncoder(); continue }
                                    val inBuf = e.getInputBuffer(inIdx)!!
                                    val chunk = minOf(remaining, inBuf.capacity())
                                    pcm.position(offset); pcm.limit(offset + chunk)
                                    inBuf.clear(); inBuf.put(pcm)
                                    e.queueInputBuffer(inIdx, 0, chunk,
                                        info.presentationTimeUs, 0)
                                    offset += chunk; remaining -= chunk
                                }
                            }
                            dec.releaseOutputBuffer(idx, false)
                            if (eos) {
                                decoderDone = true
                                val e2 = enc
                                if (e2 != null) {
                                    var sent = false
                                    while (!sent) {
                                        val inIdx = e2.dequeueInputBuffer(timeoutUs)
                                        if (inIdx < 0) drainEncoder()
                                        if (inIdx >= 0) {
                                            e2.queueInputBuffer(inIdx, 0, 0,
                                                info.presentationTimeUs,
                                                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                            sent = true
                                        }
                                    }
                                } else encoderDone = true
                            }
                        }
                    }
                }
                drainEncoder()
            }
            check(muxStarted) { "encoder AAC tidak menghasilkan format" }
            m.stop()
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }
}
