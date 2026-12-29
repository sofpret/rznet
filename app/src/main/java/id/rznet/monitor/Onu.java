package id.rznet.monitor;

import java.io.IOException;
import java.util.*;

/** ONU di OLT Hioso EPON beserta redamannya, dan pencocokannya ke pelanggan PPPoE. */
final class Onu {
    private static final String ROOT = "1.3.6.1.4.1.25355.3.2.6.";
    String port = "", name = "", mac = "", matchedBy = "", status = "";   // status: kode dari OLT
    Double rx;                              // dBm, null jika tidak terbaca
    boolean unsure;                         // cocok dari MAC yang awalannya pendek

    static List<Onu> fetch(String host, int udp, String community) throws IOException {
        Map<String, Snmp.Value> names = Snmp.walk(host, udp, community, ROOT + "3.2.1.37");
        Map<String, Snmp.Value> macs = Snmp.walk(host, udp, community, ROOT + "3.2.1.11");
        Map<String, Snmp.Value> power = Snmp.walk(host, udp, community, ROOT + "14.2.1.8");
        Map<String, Snmp.Value> state = Snmp.walk(host, udp, community, ROOT + "3.2.1.39");
        Set<String> keys = new LinkedHashSet<>(macs.keySet());
        keys.addAll(names.keySet());
        List<Onu> list = new ArrayList<>();
        for (String key : keys) {
            Onu o = new Onu();
            String[] part = key.split("\\.");
            o.port = part.length >= 2 ? "PON " + part[part.length - 2] + " / ONU " + part[part.length - 1] : key;
            if (names.containsKey(key)) o.name = names.get(key).text();
            if (macs.containsKey(key)) o.mac = mac(macs.get(key).data);
            Snmp.Value st = state.get(key);
            if (st != null) o.status = st.type == 2
                    ? new java.math.BigInteger(st.data).toString() : st.text();
            Snmp.Value p = power.get(key);
            if (p == null)                  // sebagian firmware menambah angka di belakang indeks
                for (Map.Entry<String, Snmp.Value> e : power.entrySet())
                    if (e.getKey().startsWith(key + ".")) { p = e.getValue(); break; }
            if (p != null) o.rx = dbm(p.text());
            list.add(o);
        }
        return list;
    }

    /** 1 = Up, 2 = Down; kode Power Down diisi sendiri di menu Koneksi. */
    String state(String powerDownCode) {
        if (status.isEmpty()) return "";
        if (status.equals("1")) return "Up";
        if (status.equals(powerDownCode)) return "Pwr Down";
        return status.equals("2") ? "Down" : "Kode " + status;
    }

    /** Ringkasan jumlah tiap kode status per PON, untuk dibandingkan dengan web OLT. */
    static String summary(List<Onu> list) {
        Map<String, Map<String, Integer>> count = new TreeMap<>();
        for (Onu o : list)
            if (!o.status.isEmpty())
                count.computeIfAbsent(o.port.split(" /")[0], k -> new TreeMap<>()).merge(o.status, 1, Integer::sum);
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, Map<String, Integer>> pon : count.entrySet()) {
            s.append("\n").append(pon.getKey()).append(':');
            for (Map.Entry<String, Integer> c : pon.getValue().entrySet())
                s.append("  kode ").append(c.getKey()).append(" = ").append(c.getValue());
        }
        return s.length() == 0 ? "\nStatus ONU tidak terbaca" : s.toString();
    }

    /** MAC sebagai 12 digit heksa, baik dikirim 6 byte mentah maupun sebagai teks. */
    static String mac(byte[] data) {
        if (data.length == 6) {
            StringBuilder s = new StringBuilder();
            for (byte b : data) s.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
            return s.toString();
        }
        return hex(new String(data));
    }

    static String hex(String s) {
        String h = s.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.ROOT);
        return h.length() == 12 ? h : "";
    }

    static Double dbm(String text) {
        try {
            double v = Double.parseDouble(text.replace("dBm", "").trim());
            return v >= -60 && v <= 15 && v != 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Urutan: nama ONU sama dengan user PPPoE, lalu MAC sama persis, lalu MAC yang awalannya
     * dikurangi dari belakang (sampai 6 digit) dan
     * hanya ada satu kandidat. Di bawah 10 digit ditandai kurang yakin.
     */
    static int match(Collection<Customer> customers, List<Onu> onus) {
        Set<Onu> used = new HashSet<>();
        for (Customer c : customers) c.onu = null;
        for (Onu o : onus) { o.unsure = false; o.matchedBy = ""; }
        Map<String, Onu> byName = new HashMap<>();
        for (Onu o : onus) if (!o.name.isEmpty()) byName.put(o.name.toLowerCase(Locale.ROOT), o);
        for (Customer c : customers) {
            Onu o = byName.get(c.name.toLowerCase(Locale.ROOT));
            if (o != null && used.add(o)) { c.onu = o; o.matchedBy = "nama"; }
        }
        for (int length = 12; length >= 6; length--) {
            Map<String, List<Onu>> free = new HashMap<>();
            for (Onu o : onus)
                if (!used.contains(o) && !o.mac.isEmpty())
                    free.computeIfAbsent(o.mac.substring(0, length), k -> new ArrayList<>()).add(o);
            Map<String, List<Customer>> waiting = new HashMap<>();
            for (Customer c : customers) {
                String m = hex(c.mac);
                if (c.onu == null && !m.isEmpty())
                    waiting.computeIfAbsent(m.substring(0, length), k -> new ArrayList<>()).add(c);
            }
            for (Map.Entry<String, List<Customer>> e : waiting.entrySet()) {
                List<Onu> candidates = free.get(e.getKey());
                if (candidates == null || candidates.size() != 1 || e.getValue().size() != 1) continue;
                Onu o = candidates.get(0);
                used.add(o);
                e.getValue().get(0).onu = o;
                o.unsure = length < 10;
                o.matchedBy = length == 12 ? "MAC sama persis" : "MAC mirip (" + length + " digit)";
            }
        }
        return used.size();
    }
}
