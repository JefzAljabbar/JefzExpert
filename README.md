# Jefz Crossover
Crossover Mid+High / Sub lewat satu HP -> Bluetooth ke soundsystem tanpa crossover hardware, dengan EQ/RTA/Tone/Enhance seperti JefzRTA (tanpa FX).

Alur: audio global (capture) -> mono -> FIR per jalur (crossover keras + EQ + Tone + Enhance) -> routing (Normal / Swap / Mono / Senyap) -> pre/gain/balance -> volume app -> limiter (bisa diatur) -> Bluetooth.

Persiapan sekali:
1. Opsi Developer -> aktifkan "Nonaktifkan volume absolut", sambung ulang Bluetooth.
2. Volume MEDIA = 0 (suara asli senyap). Volume ALARM HP = level acuan (0 dB volume app).
3. Pengaturan -> Aksesibilitas -> "Jefz Crossover - Tombol Volume" -> aktifkan (tombol volume fisik + panel kaca).
4. Tekan Start, izinkan rekam layar. Kalau In senyap: pause lalu play ulang YouTube.

Update tanpa uninstall: ditandatangani keystore tetap app/release.keystore (jangan dihapus dari repo).
Enhance bawaan OFF. Password awal sama seperti JefzRTA.
