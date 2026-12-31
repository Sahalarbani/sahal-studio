# Sahal Studio — Pekerja Render GPU

APK pekerja render: menerima file adegan Three.js, menggambarnya dengan GPU HP
di WebView, menangkap frame deterministik seek(t), encode MediaCodec jadi MP4.
Tidak ada lokasi ditanam; tiap video cukup file adegan baru.

## Prototipe v1.0.1
- Adegan tes bawaan desa senja 9,5 detik, render 720x1280 24fps (228 frame).
- Impor file adegan .html dari penyimpanan (satu berkas, boleh import
  ./three.module.js + ./three.core.js yang disalin otomatis di sampingnya;
  adegan disajikan lewat WebViewAssetLoader (https appassets), bukan file://
  karena script module diblokir CORS dari origin file).
- Kontrak adegan: window.__ready=true dan window.renderFrame(t) menggambar
  frame waktu t lalu mengembalikan data URL JPEG canvas.
- Hasil MP4 di folder renders aplikasi, bisa diputar/dibagikan, fps
  render+encode ditampilkan jujur dari waktu nyata.

## Koneksi pekerjaan (bagian berikutnya)
Rancangan: APK polling endpoint HTTPS dengan token perangkat, menerima
paket pekerjaan (adegan + audio + metadata), render, unggah MP4 hasil.
Token dibuat di aplikasi dan hanya diterima dari Muse. Prototipe ini
belum membuka jaringan masuk; impor berkas dulu untuk membuktikan GPU.
