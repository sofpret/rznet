package id.rznet.monitor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/** SNMP v2c minimal (baca saja), cukup untuk tes koneksi OLT. */
final class Snmp {
    private static byte[] tlv(int tag, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] p : parts) body.write(p, 0, p.length);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int n = body.size();
        if (n < 128) o.write(n);
        else { o.write(0x82); o.write(n >> 8); o.write(n); }
        byte[] b = body.toByteArray();
        o.write(b, 0, b.length);
        return o.toByteArray();
    }

    private static byte[] integer(int v) {
        return tlv(2, java.math.BigInteger.valueOf(v).toByteArray());
    }

    private static byte[] oid(String dotted) {
        String[] p = dotted.split("\\.");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(Integer.parseInt(p[0]) * 40 + Integer.parseInt(p[1]));
        for (int i = 2; i < p.length; i++) {
            long v = Long.parseLong(p[i]);
            int shift = 0;
            while ((v >> (shift + 7)) > 0) shift += 7;
            for (; shift > 0; shift -= 7) o.write((int) ((v >> shift) & 0x7F) | 0x80);
            o.write((int) (v & 0x7F));
        }
        return tlv(6, o.toByteArray());
    }

    /** Posisi baca sederhana untuk data BER. */
    private static final class Reader {
        final byte[] d; int pos, tag, start, len;
        Reader(byte[] d) { this.d = d; }
        void next() {
            tag = d[pos++] & 0xFF;
            len = d[pos++] & 0xFF;
            if (len >= 128) {
                int n = len & 0x7F;
                len = 0;
                while (n-- > 0) len = (len << 8) | (d[pos++] & 0xFF);
            }
            start = pos;
        }
        void skip() { next(); pos = start + len; }
    }

    /** Mengambil nilai teks dari satu OID. */
    static String get(String host, String community, String name) throws IOException {
        byte[] varbind = tlv(0x30, oid(name), tlv(5));
        byte[] pdu = tlv(0xA0, integer(1), integer(0), integer(0), tlv(0x30, varbind));
        byte[] msg = tlv(0x30, integer(1), tlv(4, community.getBytes(StandardCharsets.UTF_8)), pdu);
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(3000);
            InetAddress addr = InetAddress.getByName(host);
            DatagramPacket in = new DatagramPacket(new byte[8192], 8192);
            for (int attempt = 0; ; attempt++) {
                s.send(new DatagramPacket(msg, msg.length, addr, 161));
                try { s.receive(in); break; }
                catch (SocketTimeoutException e) {
                    if (attempt == 1) throw new IOException("OLT tidak menjawab. Cek IP, SNMP, dan community");
                }
            }
            return parse(java.util.Arrays.copyOf(in.getData(), in.getLength()));
        }
    }

    static String parse(byte[] data) throws IOException {
        try {
            Reader r = new Reader(data);
            r.next();                 // pesan
            r.skip();                 // versi
            r.skip();                 // community
            r.next();                 // PDU
            r.skip();                 // request id
            r.next();                 // error status
            if (data[r.start] != 0) throw new IOException("OLT menolak permintaan SNMP");
            r.pos = r.start + r.len;
            r.skip();                 // error index
            r.next();                 // daftar varbind
            r.next();                 // varbind
            r.skip();                 // OID
            r.next();                 // nilai
            return new String(data, r.start, r.len, StandardCharsets.UTF_8);
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new IOException("Balasan SNMP tidak valid");
        }
    }
}
