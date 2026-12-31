package com.sahalarbani.sahalstudio.render

/**
 * Logika murni penggabungan audio (Bagian 6), tanpa Android supaya bisa
 * dites offline di JVM: sampel mana yang ditulis, urutan antar trek,
 * dan durasi hasil.
 *
 * Aturan audio original utuh termasuk outro:
 * - Sampel audio ber-PTS negatif DILEWATI, bukan digeser. Itu priming
 *   encoder AAC (sampel pemanasan sebelum t=0); pelajaran lama dari
 *   pipeline video Kisah Selanjutnya: menggeser semua PTS membuat
 *   audio meleset dari gambar, menulis PTS negatif membuat muxer/
 *   pemutar menolak atau memotong awal. Sisa sampel mempertahankan
 *   PTS aslinya persis, jadi outro tidak terpotong.
 * - Durasi hasil = durasi audio (akhir sampel audio terakhir), bukan
 *   durasi video. Render video mengikuti durasi audio sejak awal
 *   (RenderJob.durationSec = durasi audio), jadi keduanya selaras
 *   dalam toleransi satu frame.
 */
object MuxPlan {

    /** Satu sampel trek: indeks trek tujuan, PTS mikrodetik, ukuran byte. */
    data class Sample(val track: Int, val ptsUs: Long, val size: Int, val keyFrame: Boolean = false)

    /** Sampel yang layak ditulis: PTS tidak negatif, ukuran positif. */
    fun keep(sample: Sample): Boolean = sample.ptsUs >= 0 && sample.size > 0

    /**
     * Urutan tulis antar trek untuk MediaMuxer: gabung dua daftar yang
     * masing-masing sudah urut PTS menjadi satu urutan PTS menaik.
     * MediaMuxer menuntut PTS menaik per trek; menulis seluruh trek
     * video dulu baru audio membuat file yang sebagian pemutar baca
     * sebagai audio hilang/terlambat, jadi disisipkan (interleave).
     * Seri (PTS sama): video dulu, supaya frame tampil sebelum
     * suara pada cap waktu yang sama.
     */
    fun interleave(video: List<Sample>, audio: List<Sample>): List<Sample> {
        val out = ArrayList<Sample>(video.size + audio.size)
        var i = 0; var j = 0
        while (i < video.size && j < audio.size) {
            if (video[i].ptsUs <= audio[j].ptsUs) out += video[i++] else out += audio[j++]
        }
        while (i < video.size) out += video[i++]
        while (j < audio.size) out += audio[j++]
        return out
    }

    /** Pilih trek berikut yang PTS-nya lebih dulu; seri -> video (0). */
    fun nextTrack(videoPtsUs: Long?, audioPtsUs: Long?): Int = when {
        videoPtsUs == null && audioPtsUs == null -> -1
        audioPtsUs == null -> 0
        videoPtsUs == null -> 1
        videoPtsUs <= audioPtsUs -> 0
        else -> 1
    }

    /**
     * Durasi hasil dalam detik dari sampel audio yang dipertahankan:
     * PTS terakhir + durasi satu sampel (dari jarak PTS rata-rata bila
     * ada, atau [fallbackSampleDurUs]). Nol bila tidak ada sampel.
     */
    fun resultDurationSec(audioKept: List<Sample>, fallbackSampleDurUs: Long = 23_220): Double {
        if (audioKept.isEmpty()) return 0.0
        val last = audioKept.last()
        val sampleDur = if (audioKept.size >= 2) {
            val span = last.ptsUs - audioKept.first().ptsUs
            if (span > 0) span / (audioKept.size - 1) else fallbackSampleDurUs
        } else fallbackSampleDurUs
        return (last.ptsUs + sampleDur) / 1_000_000.0
    }

    /** MIME audio yang bisa disalin utuh (copy) ke MP4 oleh MediaMuxer. */
    fun canCopyToMp4(mime: String?): Boolean = mime != null && mime.lowercase() in COPYABLE

    private val COPYABLE = setOf(
        "audio/mp4a-latm", // AAC: jalur utama, copy tanpa re-encode
        "audio/3gpp",      // AMR-NB
        "audio/amr-wb",
        "audio/mpeg"       // MP3: diterima muxer MP4 Android modern;
                           // bila muxer menolak saat addTrack, pemanggil
                           // jatuh ke transcode AAC (lihat AudioMuxer)
    )
}
