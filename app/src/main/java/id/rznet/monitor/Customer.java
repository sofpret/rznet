package id.rznet.monitor;

import java.util.*;

/** Satu pelanggan PPPoE, gabungan data secret, active, interface, dan address. */
final class Customer {
    String id = "", name, comment = "", profile = "", service = "", ip = "", gateway = "",
            uptime = "", mac = "", lastOut = "";
    boolean online, disabled;
    Onu onu;                               // null jika belum cocok
    long download = -1, upload = -1;       // total byte sesi ini
    double downRate = -1, upRate = -1;     // bit per detik

    static Map<String, Customer> merge(List<Map<String, String>> secrets,
                                       List<Map<String, String>> active,
                                       List<Map<String, String>> interfaces,
                                       List<Map<String, String>> addresses) {
        Map<String, Customer> byName = new HashMap<>();
        for (Map<String, String> s : secrets) {
            Customer c = new Customer();
            c.name = s.getOrDefault("name", "?");
            c.id = s.getOrDefault(".id", "");
            c.comment = s.getOrDefault("comment", "");
            c.profile = s.getOrDefault("profile", "");
            c.service = s.getOrDefault("service", "");
            c.mac = s.getOrDefault("last-caller-id", "");
            c.lastOut = s.getOrDefault("last-logged-out", "");
            c.disabled = "true".equals(s.get("disabled"));
            byName.put(c.name, c);
        }
        for (Map<String, String> a : active) {
            String name = a.getOrDefault("name", "?");
            Customer c = byName.get(name);
            if (c == null) { c = new Customer(); c.name = name; byName.put(name, c); }
            c.online = true;
            c.ip = a.getOrDefault("address", "");
            c.uptime = a.getOrDefault("uptime", "");
            c.mac = a.getOrDefault("caller-id", c.mac);
        }
        // Interface dinamis PPPoE bernama <pppoe-NAMA>.
        for (Map<String, String> i : interfaces) {
            Customer c = byName.get(user(i.get("name")));
            if (c == null) continue;
            c.download = number(i.get("tx-byte"));   // tx router = download pelanggan
            c.upload = number(i.get("rx-byte"));
        }
        for (Map<String, String> a : addresses) {
            Customer c = byName.get(user(a.get("interface")));
            if (c != null) c.gateway = a.getOrDefault("address", "").split("/")[0];
        }
        return byName;
    }

    static String user(String iface) {
        if (iface == null || !iface.startsWith("<pppoe-") || !iface.endsWith(">")) return "";
        return iface.substring(7, iface.length() - 1);
    }

    private static long number(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return -1; }
    }

    /** Hitung kecepatan dari selisih byte dengan pembacaan sebelumnya. */
    void rate(Customer old, double seconds) {
        if (old == null || seconds <= 0 || download < 0 || old.download < 0
                || download < old.download || upload < old.upload) return;
        downRate = (download - old.download) * 8 / seconds;
        upRate = (upload - old.upload) * 8 / seconds;
    }

    static String speed(double bits) {
        if (bits < 0) return "–";
        if (bits >= 1_000_000) return String.format(Locale.ROOT, "%.1f M", bits / 1_000_000);
        return String.format(Locale.ROOT, "%.0f k", bits / 1000);
    }

    static String size(long bytes) {
        if (bytes < 0) return "–";
        if (bytes >= 1_000_000_000L) return String.format(Locale.ROOT, "%.1f GB", bytes / 1e9);
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }
}
