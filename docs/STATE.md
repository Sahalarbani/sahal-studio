# STATE
v1.0.1 perbaikan muat adegan: v1.0.0 gagal di HP (pratinjau hitam, __ready
tidak true) karena dua bug bertumpuk — script module diblokir CORS dari
file:// dan three.core.js (impor three.module.js) tidak ikut aset.
Adegan kini disajikan WebViewAssetLoader https appassets dari filesDir,
three.core.js ikut disalin (bawaan + impor), error JS/console tampil di
status UI, pratinjau dimuat saat aplikasi dibuka. Belum terbukti HP.
