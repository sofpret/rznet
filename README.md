# rznet - Monitor jaringan

Aplikasi Android tanpa server. Tahap 1: status PPPoE online/offline dari MikroTik (RouterOS v6).

## Siapkan MikroTik (ganti subnet dan password)

    /ip service enable api
    /user group add name=monitor policy=api,read,test
    /user add name=monitor group=monitor password=GANTI address=192.168.1.0/24

## Pasang

Buka halaman Releases di repo ini, unduh rznet-monitor.apk, lalu pasang.
Untuk sementara, hapus versi lama sebelum memasang build baru.

Jangan menulis password di repo ini.
