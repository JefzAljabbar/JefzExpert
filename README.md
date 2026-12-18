# JefzExpert

Editor + tester EA MQL4 / MQL5 di browser (HP). Mode MQL4/MQL5 dipilih lewat tombol di bawah nama file.

## Upload ke GitHub
1. Buat repo baru, lalu klik Add file > Upload files.
2. Ekstrak ZIP ini dan upload isinya (bukan folder pembungkusnya): `index.html`, `sw.js`, `manifest.webmanifest`, `icon-*.png`, folder `ea`.
3. Settings > Pages > Deploy from a branch > `main` / root. Buka `https://<username>.github.io/<repo>/`.

## Isi
- `index.html` - aplikasi (editor, tester visual, Uji harian).
- `ea/JefzDaily.mq4`, `ea/JefzDaily.mq5` - EA target harian + batas rugi harian (logika sama, hasil tester identik).

## Tester
- Tombol **Uji**: jalankan N hari x M seed acak, tampilkan laba/rugi per hari, % hari profit, profit factor, penurunan maks, dan LULUS/GAGAL.
- Slippage kini acak seimbang (rata-rata nol). Model lama (ekstrapolasi gerak tick terakhir) bisa dieksploitasi dengan memilih waktu entri; aktifkan lagi lewat Setelan > "Slippage model lama" = 1.
- MQL5: CTrade (Buy, Sell, BuyStop/SellStop/BuyLimit/SellLimit, PositionClose, PositionModify, OrderDelete), PositionsTotal/PositionGetTicket/PositionGet*, OrdersTotal/OrderGet*. Belum: MqlTradeRequest, handle indikator (iMA + CopyBuffer), struct.

## Konverter MQL4 <-> MQL5 (kode sumber)
- Tombol mode (MQL4/MQL5) > "Konversi kode editor ..." atau "Konversi dari file .mq4 / .mq5...". Arah dideteksi otomatis. Hasil bisa disalin atau langsung dipakai di editor mode tujuan.
- Menerjemahkan OrderSend/OrderClose/OrderModify/OrderSelect, getter Order*, Account*, MarketInfo, Bid/Ask/Point/Digits, init/start/deinit (MQL4) dan CTrade, Position*, SymbolInfo*, AccountInfo* (MQL5). Indikator berbasis handle (iMA + CopyBuffer), struct MqlTradeRequest, dan fungsi objek/History tidak otomatis; konverter memberi catatan.
- Uji: JefzDaily.mq4 -> mq5 dan mq5 -> mq4 menghasilkan angka identik dengan aslinya di tester. Tetap kompilasi hasilnya di MetaEditor.
- File .ex4/.ex5 tidak bisa diimpor: tester dan konverter hanya bekerja dari kode sumber. Dekompilasi EA terkompilasi tidak didukung.

## EA JefzDaily (3 lapis, TP per lapis, tanpa stop loss)
- Selalu ada sampai `Layers` posisi terbuka sekaligus (bawaan 3), tiap lapis punya TP sendiri; lapis baru dibuka begitu ada yang tertutup dan harga sudah berjarak `LayerGap`. Order rugi tidak pernah ditutup, jadi balance tidak turun.
- Harga seed adalah random walk tanpa keunggulan statistik. Risikonya pindah ke floating: lapis yang tersangkut menumpuk, ekuitas bisa turun dalam. Karena itu lot harus kecil terhadap saldo: bawaan `LotPer1000 = 0.001` (lot 0.01 untuk saldo 10000). Di Setelan tester, isi Balance awal 10000.
- Hasil uji headless (lot 0.01, 8 seed x 15 hari): saldo 10000 -> balance tidak turun 100% hari, tidak ada akun habis, tetapi ekuitas terendah turun sampai sekitar 47% saldo. Saldo 5000 -> 1 dari 8 akun habis. 5 lapis -> 3 dari 10 akun habis.
- Ekuitas (floating) bisa minus di tengah hari; Uji menampilkannya terpisah. Di akun riil, tren panjang searah bisa menghabiskan saldo.

## Riwayat versi
- **v5 (2026-12-18)**: tester meniru XAUUSDm Exness Standard (digits 3, kontrak 100, lot 0.01-200, spread 200 poin, harga awal 3700, candle M1). Garis Bid/Ask + harga di sumbu kanan (di belakang slider), grid harga, jam dan garis pemisah hari (per hari). SL/TP: input SL/TP (poin) di order manual, garis SL/TP berlabel harga dan estimasi P/L, log saat SL/TP kena. Play default mati. Bagian atas halaman mentok atas. Slider scroll di kanan editor. Tombol Log dan Uji pindah ke baris Buy/Sell (ikut disembunyikan). Knob slider harga bergaya kaca blur transparan.
- **v6 (2026-12-18)**: mode manual ikut kecepatan slider (saat Play jalan, geser slider harga hanya menetapkan target, tick maju sesuai kecepatan). Tombol tampil/sembunyi order manual dipaku di kanan baris Zoom/Setelan. Warna status bar APK = background halaman (#131a24); perlu build APK ulang lewat Actions (Run workflow), signature tetap sama sehingga bisa update tanpa uninstall.
- **v7 (2026-12-18)**: Play kembali seperti bawaan (menyala saat start, berlaku di mode auto maupun manual); yang default mati adalah **Auto** (mode manual). Manual: setiap ada aktivitas (slider harga digeser/ditekan) tick maju sesuai slider Kecepatan, harga mengikuti posisi slider; tanpa aktivitas dan Play mati, waktu diam. Play hidup: tick terus maju sesuai Kecepatan. Baris Reset/Order/Play/Auto/Zoom/Setelan bisa di-scroll kiri-kanan, tombol tampil/sembunyi order manual tetap di kanan dalam baris yang sama.
- **v8 (2026-12-18)**: kotak order tanpa harga, menampilkan komentar lengkap dan rata kiri. Edit kode langsung memperbarui preview (jeda 0,15 dtk; jika belum ada tick dan tidak berjalan, EA dijalankan 1 tick agar hasilnya terlihat).
- v4 dan sebelumnya: lihat riwayat commit.

Catatan: APK hanya cangkang yang membuka halaman GitHub Pages, jadi update `index.html` tidak perlu build ulang APK.
