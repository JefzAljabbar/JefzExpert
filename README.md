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

## EA JefzDaily (terus open, tanpa stop loss)
- Selalu membuka posisi baru begitu keranjang sebelumnya tertutup; menutup HANYA saat profit (`BasketTPPct`). Balance tidak pernah turun karena order rugi tidak direalisasi.
- Harga seed adalah random walk tanpa keunggulan statistik. Risikonya pindah ke floating: posisi bisa tertahan rugi lama. Karena itu lot harus kecil terhadap saldo: bawaan `LotPer1000 = 0.002` (lot 0.01 untuk saldo 5000). Di Setelan tester, isi Balance awal 5000.
- Hasil uji (saldo 5000, lot 0.01, 10 jalur seed x 10 hari): balance tidak turun di 100% hari, tidak ada akun habis. Dengan saldo 1000 dan lot 0.01, 3 dari 10 akun habis dalam 10 hari.
- Ekuitas (floating) tetap bisa minus di tengah hari; Uji menampilkannya terpisah. Di akun riil, trend panjang searah bisa menghabiskan saldo.
- `MaxLevels` > 1 mengaktifkan grid; ini jauh lebih berisiko (uji kami: hampir semua akun habis tanpa stop).
