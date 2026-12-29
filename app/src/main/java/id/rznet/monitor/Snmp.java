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

    /** Satu hasil SNMP. */
    static final class Value {
        String oid; int type; byte[] data;
        String text() { return new String(data, StandardCharsets.UTF_8).trim(); }
    }

    /** Membaca semua baris di bawah satu OID (GETNEXT berulang). */
    static java.util.Map<String, Value> walk(String host, int port, String community, String base)
            throws IOException {
        java.util.Map<String, Value> rows = new java.util.LinkedHashMap<>();
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(2000);
            InetAddress addr = InetAddress.getByName(host);
            DatagramPacket in = new DatagramPacket(new byte[8192], 8192);
            String current = base;
            for (int request = 1; request <= 5000; request++) {
                byte[] varbind = tlv(0x30, oid(current), tlv(5));
                byte[] pdu = tlv(0xA1, integer(request), integer(0), integer(0), tlv(0x30, varbind));
                byte[] msg = tlv(0x30, integer(1), tlv(4, community.getBytes(StandardCharsets.UTF_8)), pdu);
                Value v = null;
                for (int attempt = 0; v == null; attempt++) {
                    if (attempt == 3) throw new IOException("OLT berhenti menjawab");
                    s.send(new DatagramPacket(msg, msg.length, addr, port));
                    try {
                        while (v == null) {
                            in.setLength(8192);
                            s.receive(in);
                            v = decode(java.util.Arrays.copyOf(in.getData(), in.getLength()), request);
                        }
                    } catch (SocketTimeoutException ignored) { }
                }
                if (!v.oid.startsWith(base + ".") || v.type >= 0x80 || v.oid.equals(current)) return rows;
                rows.put(v.oid.substring(base.length() + 1), v);
                current = v.oid;
            }
        }
        return rows;
    }

    /** null jika balasan itu milik permintaan lain (terlambat datang). */
    private static Value decode(byte[] data, int request) throws IOException {
        try {
            Reader r = new Reader(data);
            r.next();
            r.skip();
            r.skip();
            r.next();                 // PDU
            r.next();                 // request id
            if (new java.math.BigInteger(java.util.Arrays.copyOfRange(data, r.start, r.start + r.len))
                    .intValue() != request) return null;
            r.pos = r.start + r.len;
            r.next();                 // error status
            if (data[r.start] != 0) throw new IOException("OLT menolak permintaan SNMP");
            r.pos = r.start + r.len;
            r.skip();
            r.next();
            r.next();
            r.next();                 // OID
            Value v = new Value();
            v.oid = dotted(java.util.Arrays.copyOfRange(data, r.start, r.start + r.len));
            r.pos = r.start + r.len;
            r.next();                 // nilai
            v.type = r.tag;
            v.data = java.util.Arrays.copyOfRange(data, r.start, r.start + r.len);
            return v;
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            throw new IOException("Balasan SNMP tidak valid");
        }
    }

    private static String dotted(byte[] b) {
        StringBuilder o = new StringBuilder().append((b[0] & 0xFF) / 40).append('.').append((b[0] & 0xFF) % 40);
        long v = 0;
        for (int i = 1; i < b.length; i++) {
            v = (v << 7) | (b[i] & 0x7F);
            if ((b[i] & 0x80) == 0) { o.append('.').append(v); v = 0; }
        }
        return o.toString();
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
