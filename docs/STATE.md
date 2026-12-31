# STATE
v1.0.1 perbaikan muat adegan: v1.0.0 gagal di HP (pratinjau hitam, __ready
tidak true) karena dua bug bertumpuk — script module diblokir CORS dari
file:// dan three.core.js (impor three.module.js) tidak ikut aset.
Adegan kini disajikan WebViewAssetLoader https appassets dari filesDir,
three.core.js ikut disalin (bawaan + impor), error JS/console tampil di
status UI, pratinjau dimuat saat aplikasi dibuka. Belum terbukti HP.

v1.0.2 optimasi sesudah bukti HP v1.0.1 (228 frame, 2,2 fps, 101,5 dtk,
22,52 MB, MP4 benar): render internal 540x960 upscale di surface encoder,
capture WebView.draw bitmap tanpa JPEG dataURL per frame (fallback dataURL
540 otomatis bila frame 0 terbukti hitam dari piksel), timing seek/capture/
encode ms/frame di status, bitrate 6 Mbps CBR, pratinjau renderFrame(0)
sesudah ready, favicon diabaikan, PCFShadowMap. Belum terbukti HP.

v1.0.3 diagnosis dari bukti HP v1.0.2 (228 frame, 2,6 fps, 86,8 dtk,
19,29 MB, dataurl-fallback, seek 327ms capture 17ms encode 35ms/frame,
pratinjau hitam): bottleneck seek. Audit adegan tes terukur offline:
1062 draw call, ~50k segitiga, TANPA bloom; shadow 2048, 12 PointLight,
MeshStandard flatShading + material baru tiap mesh, antialias MSAA.
Optimasi: Lambert + cache material, shadow 512, PointLight 4 tersebar,
antialias mati, bercak/rumput separuh. Diagnostik GPU di UI (renderer
string WEBGL_debug_renderer_info, vendor, maxTexture, calls, triangles,
pose/render ms dari __diag adegan; fallback canvas generik untuk adegan
impor). Capture utama PixelCopy (hardware layer), fallback dataURL bila
frame 0 hitam. Pratinjau bitmap hasil capture menimpa WebView.
Bug timestamp ketemu dari ffprobe hasil HP v1.0.1: MP4 durasi 101 dtk
bukan 9,5 (PTS jam dinding, itu sebab 19-22 MB). Encoder kini EGL/GLES
dengan eglPresentationTimeANDROID per frame + bitrate 4 Mbps CBR.
Belum terbukti HP: fps, mode capture, renderer string, durasi/ukuran.
In-app update v1.0.3: cek rilis GitHub saat buka + tombol Cek/Unduh &
pasang update, unduh APK ke cache/updates, installer intent FileProvider.
Cek DevMCP 2027-01-01 04:44 WIB: health ok v0.7.6, Sahal Studio v1.0.2
terpasang dan berjalan, Helio G35 Optimizer v3.5.1 aktif, game_list.txt
kosong (Sahal Studio tidak terdaftar), log optimizer mode Balanced CPU
capped 1.75/1.40GHz, scaling_max_freq terbaca 1750000 saat cek. Jadi
seek 327ms v1.0.2 ikut kena cap Balanced, terbukti dari log+sysfs.
Cara performance: tambah baris com.sahalarbani.sahalstudio ke
/data/adb/modules/helio_g35_optimizer/game_list.txt (belum diubah,
menunggu izin user).
Menu log v1.0.3: status/diagnostik/error JS/timing/update masuk log
tersimpan filesDir/app.log (maks 256KB, progres per frame tidak dicatat),
tombol Lihat log, Salin log (clipboard), Hapus log.

v1.0.4 dua-duanya perintah user 2027-01-01 05:15 WIB, dari audit video
diam v1.0.3 (7,9 fps, hasil diam): (1) overlay pratinjau disembunyikan
selama render supaya PixelCopy memotret WebView; verifikasi gerak sebelum
encode hash frame 0 vs tengah, identik/gagal/hitam -> fallback dataURL +
log; tunggu dua vsync sebelum capture. (2) Pipa GPU/CPU: produsen main
seek+render GPU + mulai PixelCopy async, konsumen thread CPU menunggu
capture + encode (EGL milik konsumen), pool+antrean bitmap 3 backpressure,
PTS urut. Timing seek/capture/encode tetap di log; capture kini termasuk
waktu antre copy selesai. Target hitungan log v1.0.3 seek67 capture47
encode10 mendekati tahap terlambat, BELUM terbukti HP, jangan klaim fps.

v1.0.5 dari log HP v1.0.4 (video bergerak 228 frame 5,4 fps 42,1 dtk
4,58 MB dataurl-fallback seek181 capture16 encode12 renderMs48;
PixelCopy gagal/hitam tanpa overlay; in-app update klik tombol malah
download lagi tidak bisa dipasang). Seek 181 vs render 48: selisihnya
toDataURL JPEG sinkron+base64 di dalam seek. Capture fallback baru
blob-bridge-540: canvas.toBlob async (JPEG 0,85) + ArrayBuffer biner
lewat WebMessageListener AndroidX sahalCapture, tanpa base64, encode
tumpang tindih seek berikut, antrean pipa 3 tetap. PixelCopy dicoba
overload View + layer hardware eksplisit dihapus + kode hasil dan
terang probe dicatat di log; hitam lagi -> blob bridge, bukan dipaksa.
Update akar terbukti dari manifest: REQUEST_INSTALL_PACKAGES tidak ada
dan canRequestPackageInstalls tidak pernah dicek, installer menolak
lalu tombol unduh ulang. Perbaikan: izin di manifest, cek izin ->
setelan sumber tidak dikenal, berkas terunduh utuh dipakai ulang
(tidak unduh berulang), verifikasi paket APK sebelum installer,
keterangan installer masuk log. BELUM terbukti HP, jangan klaim fps.
