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
