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

## Koneksi pekerjaan LAN + token (Bagian 4, belum rilis)
Server HTTP lokal di dalam APK, dengar di port **8777** semua antarmuka
(jaringan lokal). Token 36 heks dibuat di aplikasi saat pertama jalan,
disimpan privat di HP, ditampilkan di kartu "Koneksi pekerjaan" di UI
untuk disalin user (tombol Salin token / Token baru). Token tidak pernah
masuk repo dan tidak ditulis ke log aplikasi (log bisa dibagikan untuk
debug). Semua endpoint wajib token kecuali GET /health. Token dikirim
sebagai header `Authorization: Bearer <token>` atau `X-Token: <token>`;
token salah dijawab 401 dan diperlambat 300 ms.

| Endpoint | Token | Keterangan |
|---|---|---|
| `GET /health` | tidak | `{"ok":true,"app":"sahal-studio","version":...,"state":...}` |
| `POST /job` | wajib | Kirim pekerjaan, jawab `202 {"jobId":"job-1","state":"rendering"}`. Sedang render: `409`. |
| `GET /status` | wajib | Keadaan `idle/rendering/done/error`, progres frame, pesan, info hasil. |
| `GET /result` | wajib | MP4 hasil terakhir (`video/mp4`). Masih render `409`, belum ada hasil `404`. |

Badan `POST /job` dua pilihan:

1. JSON: `{"name":"video1","sceneHtml":"<!doctype html>...",
   "audioBase64":"...","audioName":"suara.m4a","durationSec":31.5,
   "fps":24,"width":720,"height":1280}` — `sceneHtml` boleh diganti
   `sceneHtmlBase64`; audio dan durationSec opsional.
2. `multipart/form-data`: bagian berkas `scene` (HTML) dan `audio`
   (opsional), bagian teks `name`, `durationSec`, `fps`, `width`, `height`.

Aturan: `Content-Length` wajib (chunked tidak didukung), badan maks
96 MB, adegan maks 16 MB, audio maks 64 MB, adegan harus memuat
`renderFrame`. Satu pekerjaan dalam satu waktu (WebView yang sama dengan
UI) dan **aplikasi harus tetap di depan selama render** — Android bisa
menjeda WebView latar. Pustaka adegan (three.module.js, three.core.js,
character.js) disalin otomatis di samping adegan kiriman.

Contoh dari jaringan lokal yang sama:
```
curl http://192.168.1.10:8777/health
curl -H "Authorization: Bearer <token>" -F name=video1 \
  -F scene=@adegan.html -F audio=@suara.m4a http://192.168.1.10:8777/job
curl -H "Authorization: Bearer <token>" http://192.168.1.10:8777/status
curl -H "Authorization: Bearer <token>" -o hasil.mp4 http://192.168.1.10:8777/result
```

### Sisa tunnel (belum dikerjakan, butuh user)
LAN+token di atas hanya menjangkau jaringan lokal yang sama; Muse di
luar jaringan itu belum bisa mengirim pekerjaan. Yang tersisa persis:
1. **Pilih pola tunnel** seperti DevMCP: Cloudflare Tunnel (butuh akun/
   domain user), ngrok (butuh akun + token), atau relay polling keluar
   (APK menarik pekerjaan dari endpoint HTTPS — butuh server relay +
   token perangkat). Belum ada yang dipilih/dipasang; tidak ada akun
   atau kredensial tunnel di repo.
2. **Foreground service** supaya server tetap hidup saat aplikasi di
   latar/layar mati (sekarang server mati mengikuti proses aplikasi,
   render butuh aplikasi di depan). Butuh izin + notifikasi persisten.
3. **HTTPS**: di LAN token berjalan HTTP polos (terbaca siapa pun di
   jaringan lokal yang sama). Tunnel di poin 1 menutup ini di jalur
   internet; untuk LAN murni perlu sertifikat lokal yang belum dibuat.

## Rig karakter resmi (Bagian 5, belum rilis)
`assets/scene/character.js` adalah rig resmi C (muka user wavy-user,
hoodie sage, headphone leher) + P2 (hijab dusty pink), disalin dari
`kisah-selanjutnya/karakter-tanda-tangan/character.js` tanpa ubah
perilaku. Berkas ini pustaka adegan: disalin di samping tiap adegan
(bawaan, impor, pekerjaan) seperti three.module.js, jadi adegan cukup
`import { createCharacter } from './character.js'` dengan importmap
`three` -> `./three.module.js`. API: `createCharacter('c'|'p2')`
mengembalikan rig dengan `root`, `setExpression('happy'|'surprised'|'sad')`,
`setPose('stand'|'walk'|'sit', t)`.
Adegan contoh `tes-karakter.html` (tombol "Tes karakter C+P2" di UI):
keduanya berjalan mendekati kamera 6 detik, ekspresi berganti per
segmen, `renderFrame(t)` deterministik murni fungsi t.

## Audio original utuh (Bagian 6, belum rilis)
Audio bisa diimpor di UI (tombol Impor audio) atau dikirim bersama
pekerjaan. Kontraknya: **durasi video mengikuti durasi audio** dan
audio digabung utuh termasuk outro — tidak dipotong, tidak di-fade.
Penggabungan MediaMuxer (`AudioMuxer` + logika murni `MuxPlan`):
- Trek video hasil encode + trek audio disalin sampel-per-sampel
  disisip urut PTS. AAC disalin tanpa re-encode (copy).
- Sampel priming AAC ber-PTS negatif dilewati, sampel lain tidak
  digeser, jadi sinkron dan outro persis original.
- Audio yang tidak bisa disalin ke MP4 (mis. Opus) ditranscode sekali
  ke AAC 128 kbps lalu digabung jalur yang sama; kegagalan mux
  dilaporkan, hasil video tanpa audio tidak ditimpa diam-diam.
- Durasi hasil = durasi audio (akhir sampel audio terakhir).
