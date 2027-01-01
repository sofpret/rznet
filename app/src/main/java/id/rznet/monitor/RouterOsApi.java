package id.rznet.monitor;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Klien kecil untuk API RouterOS (port 8728), mendukung login lama dan baru di v6. */
public class RouterOsApi implements Closeable {
    private final Socket socket = new Socket();
    private InputStream in;
    private OutputStream out;

    public void connect(String host, int port) throws IOException {
        socket.connect(new InetSocketAddress(host, port), 6000);
        socket.setSoTimeout(15000);
        in = new BufferedInputStream(socket.getInputStream());
        out = new BufferedOutputStream(socket.getOutputStream());
    }

    public void login(String user, String password) throws IOException {
        Map<String, String> done = new HashMap<>();
        run(done, "/login", "=name=" + user, "=password=" + password);
        String challenge = done.get("ret");
        if (challenge == null) return;              // RouterOS 6.43 ke atas
        try {                                       // RouterOS sebelum 6.43
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update((byte) 0);
            md5.update(password.getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < challenge.length(); i += 2)
                md5.update((byte) Integer.parseInt(challenge.substring(i, i + 2), 16));
            StringBuilder hex = new StringBuilder("00");
            for (byte b : md5.digest()) hex.append(String.format("%02x", b & 0xff));
            run(new HashMap<>(), "/login", "=name=" + user, "=response=" + hex);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    public List<Map<String, String>> print(String... words) throws IOException {
        return run(new HashMap<>(), words);
    }

    /** Ping dari router; tiap balasan jadi satu baris, totalnya ada di map done. */
    public List<Map<String, String>> ping(String address, int count, Map<String, String> done)
            throws IOException {
        return run(done, "/ping", "=address=" + address, "=count=" + count);
    }

    private List<Map<String, String>> run(Map<String, String> done, String... words) throws IOException {
        for (String w : words) writeWord(w);
        writeWord("");
        out.flush();
        List<Map<String, String>> rows = new ArrayList<>();
        String error = null;
        while (true) {
            String type = readWord();
            Map<String, String> attrs = new HashMap<>();
            String w;
            while (!(w = readWord()).isEmpty()) {
                int eq = w.indexOf('=', 1);
                if (w.startsWith("=") && eq > 0) attrs.put(w.substring(1, eq), w.substring(eq + 1));
            }
            if (type.equals("!re")) rows.add(attrs);
            else if (type.equals("!trap")) error = attrs.get("message");
            else if (type.equals("!fatal")) throw new IOException("MikroTik memutus koneksi");
            else if (type.equals("!done")) {
                done.putAll(attrs);
                if (error != null) throw new IOException(error);
                return rows;
            }
        }
    }

    private void writeWord(String word) throws IOException {
        byte[] b = word.getBytes(StandardCharsets.UTF_8);
        int n = b.length;
        if (n < 0x80) {
            out.write(n);
        } else if (n < 0x4000) {
            out.write((n >> 8) | 0x80); out.write(n);
        } else if (n < 0x200000) {
            out.write((n >> 16) | 0xC0); out.write(n >> 8); out.write(n);
        } else {
            out.write((n >> 24) | 0xE0); out.write(n >> 16); out.write(n >> 8); out.write(n);
        }
        out.write(b);
    }

    private int readByte() throws IOException {
        int c = in.read();
        if (c < 0) throw new EOFException("Koneksi terputus");
        return c;
    }

    private String readWord() throws IOException {
        int c = readByte(), len, extra;
        if ((c & 0x80) == 0) { len = c; extra = 0; }
        else if ((c & 0xC0) == 0x80) { len = c & 0x3F; extra = 1; }
        else if ((c & 0xE0) == 0xC0) { len = c & 0x1F; extra = 2; }
        else if ((c & 0xF0) == 0xE0) { len = c & 0x0F; extra = 3; }
        else { len = 0; extra = 4; }
        for (int i = 0; i < extra; i++) len = (len << 8) | readByte();
        if (len < 0 || len > 1_000_000) throw new IOException("Balasan API tidak valid");
        byte[] b = new byte[len];
        new DataInputStream(in).readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    @Override
    public void close() throws IOException { socket.close(); }
}
