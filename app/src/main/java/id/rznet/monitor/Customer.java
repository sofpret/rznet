package id.rznet.monitor;

import java.util.*;

/** Satu pelanggan PPPoE: gabungan /ppp/secret dan /ppp/active. */
final class Customer {
    String name, comment = "", ip = "", uptime = "", mac = "", lastOut = "";
    boolean online, disabled;

    static List<Customer> merge(List<Map<String, String>> secrets, List<Map<String, String>> active) {
        Map<String, Customer> byName = new HashMap<>();
        for (Map<String, String> s : secrets) {
            Customer c = new Customer();
            c.name = s.getOrDefault("name", "?");
            c.comment = s.getOrDefault("comment", "");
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
        List<Customer> list = new ArrayList<>(byName.values());
        // Offline di atas supaya gangguan langsung kelihatan.
        list.sort((x, y) -> x.online != y.online
                ? Boolean.compare(x.online, y.online)
                : x.name.compareToIgnoreCase(y.name));
        return list;
    }
}
