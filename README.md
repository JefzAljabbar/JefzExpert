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

## Catatan jujur tentang EA
Harga mode seed adalah random walk tanpa keunggulan statistik. JefzDaily tidak menciptakan keunggulan; ia menukar: banyak hari kecil profit, sesekali hari rugi sebesar `DayLossPct`. Hasil uji kami (360 hari, 36 jalur seed): 96,9% hari profit, 11 hari rugi sekitar -200 (20% saldo), total sedikit negatif. Jangan dipakai di akun riil mengandalkan angka ini.
