# rznet - Monitor jaringan

Aplikasi Android tanpa server. Status PPPoE, trafik, log, dan detail pelanggan dari MikroTik (RouterOS v6), plus tes koneksi OLT.
Font: Chakra Petch (lisensi OFL, lihat app/src/main/assets/OFL.txt).

## Siapkan MikroTik (ganti subnet dan password)

    /ip service enable api
    /user group add name=monitor policy=api,read,test
    /user add name=monitor group=monitor password=GANTI address=192.168.1.0/24

## Pasang

Buka halaman Releases di repo ini, unduh rznet-monitor.apk, lalu pasang.
Untuk sementara, hapus versi lama sebelum memasang build baru.

Jangan menulis password di repo ini.
