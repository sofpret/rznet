package id.rznet.monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int BG = 0xFFF3F6FB, CARD = 0xFFFFFFFF, LINE = 0xFFE3E8F2, ACCENT = 0xFF2F6BFF,
            TEXT = 0xFF111C33, MUTED = 0xFF65718A, GREEN = 0xFF12936B, RED = 0xFFE5484D, ORANGE = 0xFFD97706;
    private static final String[] PAGES = {"Pelanggan", "Bandwidth", "Log", "Koneksi"};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService oltWorker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::poll;

    private SharedPreferences prefs;
    private Typeface regular, bold;
    private GlassBar bar;
    private FrameLayout body;
    private TextView title, linkState, clock, onCount, offCount;
    private long clockBase = -1, clockAt;    // detik sejak tengah malam menurut MikroTik
    private final List<String> interfaces = new ArrayList<>(), profiles = new ArrayList<>();
    private final List<double[]> traffic = new ArrayList<>();
    private String iface = "";
    private Spinner spinner;
    private ChartView chart;
    private TextView inValue, outValue, toggle;
    private final TextView[] menu = new TextView[PAGES.length];
    private int page, sort, direction = 1;
    private boolean resumed, busy;
    private String query = "", selected, error = "";

    private final List<Customer> shown = new ArrayList<>();
    private Map<String, Customer> customers = new HashMap<>();
    private final List<Map<String, String>> logs = new ArrayList<>();
    private BaseAdapter customerAdapter, logAdapter;
    private final TextView[] heads = new TextView[3];
    private final Map<String, TextView> detail = new HashMap<>();

    private List<Onu> onus = new ArrayList<>();
    private boolean oltBusy, oltFailed;
    private long oltAt, oltSaved;          // oltSaved: jam data redaman terakhir
    private TextView oltState;
    private History history;
    private Map<String, Boolean> onlineState;      // worker: status online poll sebelumnya
    private TextView pingButton;                   // tombol di halaman detail
    private String pingAvg = "", pingLoss = "";    // hasil ping terakhir pelanggan yang dibuka
    private TextView oltCount;                     // hitungan ONU yatim di halaman pelanggan
    private LinearLayout topBox;                   // daftar top trafik di halaman Bandwidth
    private Map<String, long[]> rateBytes;         // worker: byte interface untuk laju pelanggan
    private long rateAt;

    // Hanya dipakai di thread worker.
    private RouterOsApi api;
    private List<Map<String, String>> secrets;
    private Map<String, Customer> previous = new HashMap<>();
    private long previousAt, secretsAt;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("router", MODE_PRIVATE);
        regular = Typeface.create("sans-serif", Typeface.NORMAL);
        bold = Typeface.create("sans-serif-medium", Typeface.BOLD);
        iface = prefs.getString("iface", "");

        LinearLayout main = column(0);
        main.setBackgroundColor(BG);
        LinearLayout head = row();
        head.setPadding(dp(18), dp(14), dp(18), dp(6));
        LinearLayout left = column(0);
        left.addView(label("RZNet", 12, MUTED, false));
        title = label("", 24, TEXT, true);
        left.addView(title);
        head.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout right = column(0);
        right.setGravity(Gravity.END);
        clock = label("--:--:--", 20, TEXT, true);
        clock.setFontFeatureSettings("tnum");
        linkState = label("Belum tersambung", 11, MUTED, false);
        linkState.setSingleLine();
        linkState.setEllipsize(TextUtils.TruncateAt.END);
        linkState.setMaxWidth(dp(190));
        right.addView(clock);
        right.addView(linkState);
        head.addView(right);
        main.addView(head);
        oltState = label("", 12, MUTED, false);
        oltState.setPadding(dp(18), 0, dp(18), dp(4));
        main.addView(oltState);
        body = new FrameLayout(this);
        main.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        FrameLayout root = new FrameLayout(this);
        root.addView(main, new FrameLayout.LayoutParams(-1, -1));
        bar = new GlassBar(this, main);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        for (int i = 0; i < PAGES.length; i++) {
            final int target = i;
            menu[i] = label(PAGES[i], 12, MUTED, true);
            menu[i].setGravity(Gravity.CENTER);
            menu[i].setPadding(0, dp(12), 0, dp(12));
            menu[i].setOnClickListener(v -> show(target));
            bar.addView(menu[i], new LinearLayout.LayoutParams(0, -2, 1));
        }
        bar.setElevation(dp(8));
        bar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(28));
                o.setAlpha(0.35f);
            }
        });
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        at.setMargins(dp(14), 0, dp(14), dp(12));
        root.addView(bar, at);
        loadOnus();
        history = new History(this);
        setContentView(root);
        show(prefs.contains("host") ? 0 : 3);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        poll();
        tickClock();
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(clockTick);
        worker.execute(this::disconnect);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        oltWorker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (selected != null || page != 0) show(0);
        else super.onBackPressed();
    }

    private final Runnable clockTick = this::tickClock;

    private void tickClock() {
        handler.removeCallbacks(clockTick);
        if (clockBase >= 0) {
            long t = (clockBase + (SystemClock.elapsedRealtime() - clockAt) / 1000) % 86400;
            clock.setText(String.format(Locale.ROOT, "%02d:%02d:%02d", t / 3600, t / 60 % 60, t % 60));
        }
        if (resumed) handler.postDelayed(clockTick, 1000);
    }

    private void setClock(List<Map<String, String>> reply) {
        if (reply.isEmpty()) return;
        String[] p = reply.get(0).getOrDefault("time", "").split(":");
        if (p.length != 3) return;
        try {
            clockBase = Integer.parseInt(p[0]) * 3600L + Integer.parseInt(p[1]) * 60 + Integer.parseInt(p[2]);
            clockAt = SystemClock.elapsedRealtime();
        } catch (NumberFormatException ignored) { }
    }

    // ---------- Pengambilan data ----------

    private void poll() {
        handler.removeCallbacks(tick);
        if (resumed) pollOlt();
        if (!resumed || busy || !prefs.contains("host")) return;
        busy = true;
        if (page == 1) { pollTraffic(); return; }
        final boolean wantLog = page == 2;
        worker.execute(() -> {
            try {
                if (api == null) connect();
                long now = SystemClock.elapsedRealtime();
                if (secrets == null || now - secretsAt > 30000) {
                    secrets = api.print("/ppp/secret/print",
                            "=.proplist=.id,name,comment,profile,service,disabled,last-caller-id,last-logged-out");
                    secretsAt = now;
                }
                Map<String, Customer> result = Customer.merge(secrets,
                        api.print("/ppp/active/print", "=.proplist=name,address,uptime,caller-id"),
                        api.print("/interface/print", "=.proplist=name,tx-byte,rx-byte"),
                        api.print("/ip/address/print", "=.proplist=address,interface"));
                long at = SystemClock.elapsedRealtime();
                for (Customer c : result.values()) c.rate(previous.get(c.name), (at - previousAt) / 1000.0);
                previous = result;
                previousAt = at;
                if (onlineState != null)
                    for (Customer c : result.values())
                        if (onlineState.getOrDefault(c.name, c.online) && !c.online)
                            history.recordDown(c.name);   // hanya tercatat selama aplikasi terbuka
                onlineState = new HashMap<>();
                for (Customer c : result.values()) onlineState.put(c.name, c.online);
                List<Map<String, String>> time = api.print("/system/clock/print");
                List<Map<String, String>> log = wantLog
                        ? api.print("/log/print", "=.proplist=time,topics,message") : null;
                runOnUiThread(() -> {
                    busy = false;
                    error = "";
                    setClock(time);
                    customers = result;
                    if (log != null) {
                        logs.clear();
                        for (int i = log.size() - 1; i >= 0 && logs.size() < 200; i--) logs.add(log.get(i));
                    }
                    update();
                    schedule(4000);
                });
            } catch (Exception ex) {
                disconnect();
                runOnUiThread(() -> {
                    busy = false;
                    error = "Gagal: " + ex.getMessage();
                    update();
                    schedule(8000);
                });
            }
        });
    }

    /** Redaman dibaca terpisah, paling sering tiap 60 detik. */
    private void pollOlt() {
        String ip = prefs.getString("olt", ""), com = prefs.getString("community", "public");
        if (oltBusy || ip.isEmpty() || (oltAt != 0 && SystemClock.elapsedRealtime() - oltAt < 60000)) return;
        oltBusy = true;
        showOltState();
        oltWorker.execute(() -> {
            List<Onu> result = null;
            try { result = Onu.fetch(ip, 161, com); }
            catch (Exception ignored) { }  // data lama dipertahankan; sebabnya terlihat lewat "Simpan & tes"
            final List<Onu> list = result;
            runOnUiThread(() -> {
                oltBusy = false;
                oltAt = SystemClock.elapsedRealtime();
                oltFailed = list == null || list.isEmpty();
                if (!oltFailed) { onus = list; saveOnus(ip); update(); recordSignals(); }
                showOltState();
            });
        });
    }

    private void showOltState() {
        boolean configured = !prefs.getString("olt", "").isEmpty();
        oltState.setVisibility(configured ? View.VISIBLE : View.GONE);
        String time = oltSaved == 0 ? "" : new java.text.SimpleDateFormat(
                android.text.format.DateUtils.isToday(oltSaved) ? "HH:mm" : "d/M HH:mm", Locale.ROOT)
                .format(new Date(oltSaved));
        String old = time.isEmpty() ? "" : " · data " + time;
        if (oltBusy) oltState.setText("◌ Sedang membaca redaman..." + old);
        else if (oltFailed) oltState.setText("Gagal membaca redaman" + old);
        else oltState.setText(time.isEmpty() ? "Redaman belum dibaca" : "Redaman diperbarui " + time);
        oltState.setTextColor(oltBusy ? ACCENT : oltFailed ? ORANGE : MUTED);
    }

    /** Hasil terakhir disimpan supaya redaman langsung tampil saat aplikasi dibuka. */
    private void saveOnus(String ip) {
        oltSaved = System.currentTimeMillis();
        try {
            org.json.JSONArray list = new org.json.JSONArray();
            for (Onu o : onus)
                list.put(new org.json.JSONObject().put("port", o.port).put("name", o.name)
                        .put("mac", o.mac).put("status", o.status).put("rx", o.rx));      // rx null tidak ikut ditulis
            getSharedPreferences("onu", MODE_PRIVATE).edit().putString("ip", ip)
                    .putLong("time", oltSaved).putString("list", list.toString()).apply();
        } catch (org.json.JSONException ignored) { }
    }

    private void loadOnus() {
        SharedPreferences cache = getSharedPreferences("onu", MODE_PRIVATE);
        if (cache.getString("ip", "").equals(prefs.getString("olt", ""))) try {
            org.json.JSONArray list = new org.json.JSONArray(cache.getString("list", "[]"));
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject j = list.getJSONObject(i);
                Onu o = new Onu();
                o.port = j.optString("port");
                o.name = j.optString("name");
                o.mac = j.optString("mac");
                o.status = j.optString("status");
                if (j.has("rx")) o.rx = j.getDouble("rx");
                onus.add(o);
            }
            oltSaved = cache.getLong("time", 0);
        } catch (org.json.JSONException e) {
            onus.clear();
        }
        showOltState();
    }

    private static int withSignal(List<Onu> list) {
        int n = 0;
        for (Onu o : list) if (o.rx != null) n++;
        return n;
    }

    private int signalColor(Double rx) {
        return rx == null ? MUTED : rx <= -27 ? RED : rx <= -24 ? ORANGE : GREEN;
    }

    private String onuState(Customer c) {
        return c.onu == null ? "" : c.onu.state(prefs.getString("pwrcode", ""));
    }

    private static String signal(Customer c) {
        return c.onu == null || c.onu.rx == null ? "–" : String.format(Locale.ROOT, "%.1f", c.onu.rx);
    }

    /** Simpan contoh redaman tiap pelanggan, paling rapat tiap 5 menit. */
    private void recordSignals() {
        Map<String, Double> signals = new HashMap<>();
        for (Customer c : customers.values())
            if (c.onu != null && c.onu.rx != null) signals.put(c.name, c.onu.rx);
        history.recordSignals(signals);
    }

    /** Halaman Bandwidth: baca satu interface, plus laju tiap pelanggan dari penghitung byte. */
    private void pollTraffic() {
        final String wanted = iface;
        final boolean needList = interfaces.isEmpty();
        worker.execute(() -> {
            try {
                if (api == null) connect();
                List<Map<String, String>> rows = api.print("/interface/print",
                        "=.proplist=name,type,tx-byte,rx-byte");
                List<String> names = new ArrayList<>();
                if (needList)
                    for (Map<String, String> i : rows)
                        if (!i.getOrDefault("name", "<").startsWith("<")) names.add(i.get("name"));
                Map<String, long[]> bytes = new HashMap<>();
                for (Map<String, String> i : rows) {
                    String u = Customer.user(i.get("name"));
                    if (!u.isEmpty()) bytes.put(u, new long[]{
                            Customer.number(i.get("tx-byte")), Customer.number(i.get("rx-byte"))});
                }
                String target = !wanted.isEmpty() ? wanted : names.isEmpty() ? "" : names.get(0);
                List<Map<String, String>> speed = target.isEmpty() ? new ArrayList<>()
                        : api.print("/interface/monitor-traffic", "=interface=" + target, "=once=");
                List<Map<String, String>> time = api.print("/system/clock/print");
                long at = SystemClock.elapsedRealtime();
                if (rateBytes != null && at - rateAt > 500) {
                    double seconds = (at - rateAt) / 1000.0;
                    for (Customer c : customers.values()) {
                        long[] was = rateBytes.get(c.name), now = bytes.get(c.name);
                        if (was == null || now == null || was[0] < 0 || was[1] < 0
                                || now[0] < 0 || now[1] < 0 || now[0] < was[0] || now[1] < was[1])
                            continue;
                        c.downRate = (now[0] - was[0]) * 8 / seconds;   // tx router = download pelanggan
                        c.upRate = (now[1] - was[1]) * 8 / seconds;
                    }
                }
                rateBytes = bytes;
                rateAt = at;
                runOnUiThread(() -> {
                    busy = false;
                    error = "";
                    setClock(time);
                    if (needList) {
                        interfaces.addAll(names);
                        if (!interfaces.contains(iface)) iface = target;
                        fillSpinner();
                    }
                    if (!speed.isEmpty() && target.equals(iface)) addPoint(speed.get(0));
                    update();
                    schedule(2000);
                });
            } catch (Exception ex) {
                disconnect();
                runOnUiThread(() -> {
                    busy = false;
                    error = "Gagal: " + ex.getMessage();
                    // Interface tersimpan mungkin sudah tidak ada.
                    iface = "";
                    interfaces.clear();
                    traffic.clear();
                    update();
                    schedule(5000);
                });
            }
        });
    }

    private void addPoint(Map<String, String> speed) {
        try {
            traffic.add(new double[]{Double.parseDouble(speed.get("rx-bits-per-second")),
                    Double.parseDouble(speed.get("tx-bits-per-second"))});
        } catch (NumberFormatException | NullPointerException e) {
            return;
        }
        while (traffic.size() > ChartView.POINTS) traffic.remove(0);
        if (chart == null) return;
        double[] last = traffic.get(traffic.size() - 1);
        inValue.setText(Customer.speed(last[0]) + "bps");
        outValue.setText(Customer.speed(last[1]) + "bps");
        chart.invalidate();
        bar.invalidate();
    }

    private void schedule(long delay) {
        handler.removeCallbacks(tick);
        if (resumed) handler.postDelayed(tick, delay);
    }

    private void connect() throws Exception {
        RouterOsApi next = new RouterOsApi();
        try {
            next.connect(prefs.getString("host", ""), Integer.parseInt(prefs.getString("port", "8728")));
            next.login(prefs.getString("user", ""), secret("pass"));
        } catch (Exception e) {
            next.close();
            throw e;
        }
        api = next;
    }

    private void disconnect() {
        if (api != null) try { api.close(); } catch (IOException ignored) { }
        api = null;
        secrets = null;
    }

    private String secret(String key) throws Exception {
        String stored = prefs.getString(key, "");
        return stored.isEmpty() ? "" : SecretStore.decrypt(stored);
    }

    // ---------- Halaman ----------

    private void show(int target) {
        page = target;
        selected = null;
        hideKeyboard();
        body.removeAllViews();
        detail.clear();
        customerAdapter = null;
        logAdapter = null;
        chart = null;
        spinner = null;
        pingButton = null;
        topBox = null;
        onCount = offCount = oltCount = null;
        title.setText(PAGES[page]);
        for (int i = 0; i < menu.length; i++) {
            menu[i].setBackground(i == page ? shape(ACCENT, ACCENT, 22) : null);
            menu[i].setTextColor(i == page ? CARD : MUTED);
        }
        if (page == 0) customerPage();
        else if (page == 1) bandwidthPage();
        else if (page == 2) logPage();
        else connectionPage();
        update();
        bar.invalidate();
        if (page != 3) poll();
    }

    private void update() {
        Onu.match(customers.values(), onus);
        int online = 0;
        for (Customer c : customers.values()) if (c.online) online++;
        if (onCount != null) {
            onCount.setText(customers.isEmpty() ? "–" : String.valueOf(online));
            offCount.setText(customers.isEmpty() ? "–" : String.valueOf(customers.size() - online));
        }
        if (oltCount != null) {
            int yatim = 0;
            for (Onu o : onus) if (o.matchedBy.isEmpty()) yatim++;
            oltCount.setText(onus.isEmpty() ? "–" : String.valueOf(yatim));
        }
        boolean ok = error.isEmpty() && clockBase >= 0;
        linkState.setText(!error.isEmpty() ? error : ok ? "● jam MikroTik" : "Belum tersambung");
        linkState.setTextColor(ok ? GREEN : error.isEmpty() ? MUTED : RED);
        if (selected != null) updateDetail();
        else if (page == 0) filter();
        else if (page == 1) fillTop();
        else if (logAdapter != null) logAdapter.notifyDataSetChanged();
        bar.invalidate();
    }

    private TextView counter(LinearLayout card, String name, int color) {
        LinearLayout box = column(0);
        box.addView(label(name, 12, MUTED, false));
        TextView number = label("–", 26, color, true);
        box.addView(number);
        card.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        return number;
    }

    private void customerPage() {
        LinearLayout box = column(0);
        LinearLayout summary = row();
        summary.setBackground(shape(CARD, LINE, 18));
        summary.setPadding(dp(16), dp(10), dp(12), dp(10));
        onCount = counter(summary, "Online", GREEN);
        offCount = counter(summary, "Offline", RED);
        oltCount = counter(summary, "ONU yatim", ORANGE);
        ((ViewGroup) oltCount.getParent()).setOnClickListener(v -> orphanPage());
        TextView add = button("+ User");
        add.setOnClickListener(v -> addUserPage());
        summary.addView(add);
        box.addView(summary, margins(12, 2));
        EditText search = input("Cari pelanggan", query, InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { query = s.toString(); filter(); }
            public void afterTextChanged(Editable e) { }
        });
        box.addView(search, margins(8, 8));
        LinearLayout head = row();
        head.setPadding(dp(12), 0, dp(12), 0);
        for (int i = 0; i < 3; i++) {
            final int column = i;
            heads[i] = cell("", MUTED, i > 0, true);
            heads[i].setOnClickListener(v -> {
                direction = sort == column ? -direction : 1;
                sort = column;
                filter();
            });
            head.addView(heads[i], width(i));
        }
        box.addView(head);
        customerAdapter = new Adapter() {
            public int getCount() { return shown.size(); }
            public View getView(int i, View reuse, ViewGroup parent) {
                LinearLayout line = (LinearLayout) reuse;
                if (line == null) {
                    line = row();
                    line.setPadding(dp(12), 0, dp(12), 0);
                    for (int k = 0; k < 3; k++) line.addView(cell("", TEXT, k > 0, false), width(k));
                }
                Customer c = shown.get(i);
                TextView name = (TextView) line.getChildAt(0);
                name.setText("● " + c.name + (c.disabled ? " (nonaktif)" : ""));
                name.setTextColor(c.online ? GREEN : c.disabled ? MUTED : RED);
                TextView rx = (TextView) line.getChildAt(1);
                rx.setText(signal(c) + (c.onu != null && c.onu.unsure && c.onu.rx != null ? " ?" : ""));
                rx.setTextColor(signalColor(c.onu == null ? null : c.onu.rx));
                TextView last = (TextView) line.getChildAt(2);
                String state = onuState(c);
                // Pelanggan offline menampilkan kondisi ONU-nya.
                last.setText(c.online ? Customer.speed(c.downRate) : state.isEmpty() ? "–" : state);
                last.setTextColor(c.online ? TEXT : state.equals("Pwr Down") ? ORANGE : RED);
                return line;
            }
        };
        ListView list = list(customerAdapter);
        padForBar(list);
        list.setOnItemClickListener((p, v, i, id) -> detailPage(shown.get(i).name));
        box.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        body.addView(box);
    }

    private void filter() {
        if (customerAdapter == null) return;
        String q = query.toLowerCase(Locale.ROOT);
        shown.clear();
        for (Customer c : customers.values())
            if ((c.name + " " + c.comment + " " + c.ip + " " + c.mac).toLowerCase(Locale.ROOT).contains(q))
                shown.add(c);
        Comparator<Customer> by = (a, b) -> a.name.compareToIgnoreCase(b.name);
        if (sort == 2) by = Comparator.<Customer>comparingDouble(c -> c.online ? c.downRate : -2).thenComparing(by);
        shown.sort(direction > 0 ? by : by.reversed());
        if (sort == 1) {
            // Terjelek dulu (atau sebaliknya); yang tidak terbaca selalu di bawah.
            Comparator<Double> order = direction > 0 ? Comparator.naturalOrder() : Comparator.reverseOrder();
            shown.sort(Comparator.<Customer, Double>comparing(
                    c -> c.onu == null ? null : c.onu.rx, Comparator.nullsLast(order))
                    .thenComparing(c -> c.name, String.CASE_INSENSITIVE_ORDER));
        }
        String[] names = {"Nama", "Redaman", "Trafik"};
        for (int i = 0; i < 3; i++)
            heads[i].setText(names[i] + (sort == i ? (direction > 0 ? " ▲" : " ▼") : ""));
        customerAdapter.notifyDataSetChanged();
    }

    private void detailPage(String name) {
        hideKeyboard();
        selected = name;
        pingAvg = pingLoss = "";
        body.removeAllViews();
        detail.clear();
        title.setText("Detail");
        LinearLayout box = column(14);
        TextView back = label("← Kembali", 14, MUTED, false);
        back.setPadding(0, 0, 0, dp(10));
        back.setOnClickListener(v -> show(0));
        box.addView(back);
        box.addView(label(name, 22, ACCENT, true));
        value(box, "Status");
        section(box, "Trafik");
        value(box, "Download");
        value(box, "Upload");
        value(box, "Total download");
        value(box, "Total upload");
        section(box, "Koneksi");
        value(box, "IP address");
        value(box, "Gateway");
        value(box, "MAC (caller-id)");
        value(box, "Profile");
        value(box, "Service");
        value(box, "Uptime");
        value(box, "Terakhir putus");
        value(box, "Catatan");
        section(box, "Optik");
        value(box, "Status ONU");
        value(box, "Redaman");
        value(box, "Port ONU");
        value(box, "Nama ONU");
        value(box, "MAC ONU");
        value(box, "Cocok lewat");
        section(box, "Ping");
        value(box, "Hasil ping");
        value(box, "Packet loss");
        pingButton = button("Ping pelanggan");
        pingButton.setOnClickListener(v -> runPing());
        box.addView(pingButton, margins(0, 10));
        section(box, "Riwayat");
        value(box, "Putus 24 jam");
        value(box, "Putus 7 hari");
        LinearLayout chartCard = column(12);
        chartCard.setBackground(shape(CARD, LINE, 18));
        chartCard.addView(new SignalChart(this,
                history.signalHistory(name, System.currentTimeMillis() - 7L * 86400000)),
                new LinearLayout.LayoutParams(-1, dp(150)));
        chartCard.addView(label("Redaman 7 hari terakhir", 12, MUTED, false));
        box.addView(chartCard, margins(0, 10));
        TextView open = button("Buka router");
        open.setOnClickListener(v -> openRouter());
        box.addView(open, margins(0, 16));
        toggle = label("", 15, RED, true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setBackground(shape(CARD, LINE, 14));
        toggle.setPadding(dp(14), dp(12), dp(14), dp(12));
        toggle.setOnClickListener(v -> confirmToggle());
        box.addView(toggle, margins(0, 10));
        scroll(box);
        updateDetail();
    }

    private void updateDetail() {
        Customer c = customers.get(selected);
        if (c == null) return;
        set("Status", c.online ? "Online" : c.disabled ? "Nonaktif" : "Offline");
        detail.get("Status").setTextColor(c.online ? GREEN : RED);
        set("Download", c.online ? Customer.speed(c.downRate) + "bps" : "–");
        set("Upload", c.online ? Customer.speed(c.upRate) + "bps" : "–");
        set("Total download", Customer.size(c.download));
        set("Total upload", Customer.size(c.upload));
        set("IP address", c.ip);
        set("Gateway", c.gateway);
        set("MAC (caller-id)", c.mac);
        set("Profile", c.profile);
        set("Service", c.service);
        set("Uptime", c.uptime);
        set("Terakhir putus", c.lastOut);
        set("Catatan", c.comment);
        set("Status ONU", onuState(c));
        set("Redaman", c.onu == null || c.onu.rx == null ? "" : signal(c) + " dBm");
        detail.get("Redaman").setTextColor(signalColor(c.onu == null ? null : c.onu.rx));
        set("Port ONU", c.onu == null ? "" : c.onu.port);
        set("Nama ONU", c.onu == null ? "" : c.onu.name);
        set("MAC ONU", c.onu == null ? "" : c.onu.mac);
        set("Cocok lewat", c.onu == null ? "" : c.onu.matchedBy + (c.onu.unsure ? " – cek lagi" : ""));
        long now = System.currentTimeMillis();
        set("Putus 24 jam", String.valueOf(history.downCount(selected, now - 86400000L)));
        set("Putus 7 hari", String.valueOf(history.downCount(selected, now - 7L * 86400000L)));
        set("Hasil ping", pingAvg);
        set("Packet loss", pingLoss);
        toggle.setText(c.disabled ? "Aktifkan user" : "Nonaktifkan user");
        toggle.setTextColor(c.disabled ? GREEN : RED);
        toggle.setVisibility(c.id.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private interface Job { void run(RouterOsApi api) throws Exception; }

    /** Menjalankan perintah yang mengubah MikroTik, lalu memuat ulang data. */
    private void change(Job job, String done, Runnable after) {
        toast("Memproses...");
        worker.execute(() -> {
            try {
                if (api == null) connect();
                job.run(api);
                secrets = null;
                runOnUiThread(() -> {
                    toast(done);
                    if (after != null) after.run();
                    handler.post(tick);
                });
            } catch (Exception ex) {
                String m = String.valueOf(ex.getMessage());
                if (m.contains("permission")) m = "User MikroTik belum punya izin write";
                final String message = m;
                disconnect();
                runOnUiThread(() -> new AlertDialog.Builder(this).setTitle("Gagal")
                        .setMessage(message).setPositiveButton("OK", null).show());
            }
        });
    }

    private void confirmToggle() {
        Customer c = customers.get(selected);
        if (c == null) return;
        final boolean enable = c.disabled;
        final String id = c.id, name = c.name;
        new AlertDialog.Builder(this)
                .setTitle((enable ? "Aktifkan " : "Nonaktifkan ") + name + "?")
                .setMessage(enable ? "Pelanggan bisa tersambung lagi."
                        : "Internet pelanggan ini akan langsung terputus.")
                .setPositiveButton(enable ? "Aktifkan" : "Nonaktifkan", (d, w) -> change(api -> {
                    api.print("/ppp/secret/set", "=.id=" + id, "=disabled=" + (enable ? "no" : "yes"));
                    if (!enable)
                        for (Map<String, String> a : api.print("/ppp/active/print", "=.proplist=.id", "?name=" + name))
                            api.print("/ppp/active/remove", "=.id=" + a.get(".id"));
                }, enable ? "User diaktifkan" : "User dinonaktifkan", null))
                .setNegativeButton("Batal", null)
                .show();
    }

    /** Ping pelanggan dari router, empat paket. */
    private void runPing() {
        Customer c = customers.get(selected);
        if (c == null) return;
        if (!c.online || c.ip.isEmpty()) { toast("Pelanggan sedang offline"); return; }
        final String ip = c.ip, who = c.name;
        pingButton.setEnabled(false);
        pingButton.setText("Menjalankan ping...");
        worker.execute(() -> {
            String avg = "", loss;
            try {
                if (api == null) connect();
                Map<String, String> done = new HashMap<>();
                List<Map<String, String>> reply = api.ping(ip, 4, done);
                int received = 0, lost = 0;
                double min = Double.MAX_VALUE, max = -1, sum = 0;
                for (Map<String, String> row : reply) {
                    String t = row.get("time");
                    if (t != null && !t.isEmpty()) {
                        try {                    // nilai seperti "12ms"
                            double ms = Double.parseDouble(t.replace("ms", "").trim());
                            received++; sum += ms; min = Math.min(min, ms); max = Math.max(max, ms);
                        } catch (NumberFormatException ignored) { }
                    } else if (!row.getOrDefault("status", "").isEmpty()) lost++;
                }
                if (received == 0 && done.containsKey("avg-rtt")) {
                    // Sebagian firmware hanya melaporkan total di balasan akhir.
                    int sent = (int) Customer.number(done.get("sent-packets"));
                    String drop = done.getOrDefault("packet-loss", "").replace("%", "");
                    avg = done.getOrDefault("min-rtt", "").replace("ms", "").trim() + "/"
                            + done.get("avg-rtt").replace("ms", "").trim() + "/"
                            + done.getOrDefault("max-rtt", "").replace("ms", "").trim() + " ms";
                    loss = (drop.isEmpty() ? "" : drop + "% ") + "dari " + sent + " ping";
                } else if (received > 0) {
                    avg = String.format(Locale.ROOT, "%.0f/%.0f/%.0f ms", min, sum / received, max);
                    loss = lost * 100 / (lost + received) + "% dari " + (lost + received) + " ping";
                } else {
                    int total = lost + received;
                    loss = total == 0 ? "Tidak ada balasan" : "100% dari " + total + " ping";
                }
            } catch (Exception ex) {
                disconnect();
                loss = "Gagal: " + ex.getMessage();
            }
            final String a = avg, l = loss;
            runOnUiThread(() -> {
                if (!who.equals(selected)) return;   // pelanggan lain sudah dibuka
                pingAvg = a;
                pingLoss = l;
                if (pingButton != null) {
                    pingButton.setEnabled(true);
                    pingButton.setText("Ping pelanggan");
                }
                updateDetail();
            });
        });
    }

    /** ONU di OLT yang tidak cocok ke pelanggan mana pun. */
    private void orphanPage() {
        hideKeyboard();
        selected = "";                     // bukan nama pelanggan; updateDetail berhenti sendiri
        body.removeAllViews();
        detail.clear();
        customerAdapter = null;
        onCount = offCount = oltCount = null;
        title.setText("ONU yatim");
        LinearLayout box = column(14);
        TextView back = label("← Kembali", 14, MUTED, false);
        back.setPadding(0, 0, 0, dp(10));
        back.setOnClickListener(v -> show(0));
        box.addView(back);
        box.addView(label("ONU terbaca di OLT tetapi tidak cocok ke pelanggan mana pun",
                13, MUTED, false));
        LinearLayout card = column(4);
        card.setBackground(shape(CARD, LINE, 18));
        List<Onu> yatim = new ArrayList<>();
        for (Onu o : onus) if (o.matchedBy.isEmpty()) yatim.add(o);
        if (yatim.isEmpty())
            card.addView(label(onus.isEmpty() ? "OLT belum terbaca" : "Semua ONU sudah punya pelanggan",
                    13, onus.isEmpty() ? MUTED : GREEN, false));
        String pwr = prefs.getString("pwrcode", "");
        for (Onu o : yatim) {
            LinearLayout head = row();
            head.setPadding(0, dp(6), 0, 0);
            TextView port = label(o.port, 13, TEXT, true);
            head.addView(port, new LinearLayout.LayoutParams(0, -2, 1));
            String state = o.state(pwr);
            TextView status = label(state.isEmpty() ? "–" : state, 13,
                    state.equals("Up") ? GREEN : state.equals("Pwr Down") ? ORANGE : RED, true);
            status.setGravity(Gravity.END);
            head.addView(status, new LinearLayout.LayoutParams(-2, -2));
            card.addView(head);
            card.addView(label((o.name.isEmpty() ? "(tanpa nama)" : o.name) + "  ·  "
                    + (o.mac.isEmpty() ? "MAC tidak terbaca" : o.mac), 13, MUTED, false));
            card.addView(label(o.rx == null ? "Redaman tidak terbaca"
                    : String.format(Locale.ROOT, "Redaman %.1f dBm", o.rx), 13,
                    o.rx == null ? MUTED : signalColor(o.rx), false));
        }
        box.addView(card, margins(0, 10));
        scroll(box);
    }

    private void addUserPage() {
        selected = null;
        body.removeAllViews();
        customerAdapter = null;
        onCount = offCount = null;
        title.setText("User baru");
        int text = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        LinearLayout box = column(16);
        EditText name = field(box, "Nama (username PPPoE)", "", text);
        EditText pass = field(box, "Password", "", text);
        box.addView(label("Profile", 12, MUTED, false), margins(0, 8));
        Spinner profile = new Spinner(this);
        profile.setBackground(shape(CARD, LINE, 14));
        box.addView(profile, new LinearLayout.LayoutParams(-1, dp(48)));
        EditText note = field(box, "Catatan (alamat / no. HP)", "", text);
        TextView save = button("Simpan");
        save.setOnClickListener(v -> {
            String n = name.getText().toString().trim(), p = pass.getText().toString();
            if (n.isEmpty() || p.isEmpty()) { toast("Nama dan password wajib diisi"); return; }
            if (customers.containsKey(n)) { toast("Nama sudah dipakai"); return; }
            if (profile.getSelectedItem() == null) { toast("Daftar profile belum terbaca"); return; }
            String pr = profile.getSelectedItem().toString(), c = note.getText().toString().trim();
            hideKeyboard();
            save.setEnabled(false);
            change(api -> api.print("/ppp/secret/add", "=name=" + n, "=password=" + p, "=profile=" + pr,
                    "=service=pppoe", "=comment=" + c), "User " + n + " ditambahkan", () -> show(0));
            handler.postDelayed(() -> save.setEnabled(true), 5000);
        });
        box.addView(save, margins(0, 16));
        TextView cancel = label("Batal", 14, MUTED, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(14), 0, dp(14));
        cancel.setOnClickListener(v -> { hideKeyboard(); show(0); });
        box.addView(cancel);
        scroll(box);
        selected = null;
        page = 3;                          // supaya pembaruan data tidak menimpa isian
        worker.execute(() -> {
            try {
                if (api == null) connect();
                List<String> names = new ArrayList<>();
                for (Map<String, String> m : api.print("/ppp/profile/print", "=.proplist=name"))
                    names.add(m.get("name"));
                runOnUiThread(() -> {
                    profiles.clear();
                    profiles.addAll(names);
                    profile.setAdapter(new ArrayAdapter<>(this,
                            android.R.layout.simple_spinner_dropdown_item, profiles));
                });
            } catch (Exception ex) {
                disconnect();
                runOnUiThread(() -> toast("Gagal membaca profile: " + ex.getMessage()));
            }
        });
    }

    private void bandwidthPage() {
        LinearLayout box = column(14);
        box.addView(label("Interface", 12, MUTED, false));
        spinner = new Spinner(this);
        spinner.setBackground(shape(CARD, LINE, 14));
        box.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout values = row();
        inValue = speedCard(values, "↓ Masuk", ChartView.IN);
        values.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));
        outValue = speedCard(values, "↑ Keluar", ChartView.OUT);
        box.addView(values, margins(0, 10));
        chart = new ChartView(this, traffic);
        LinearLayout card = column(12);
        card.setBackground(shape(CARD, LINE, 18));
        card.addView(chart, new LinearLayout.LayoutParams(-1, dp(220)));
        card.addView(label("Sekitar 2 menit terakhir", 12, MUTED, false));
        box.addView(card, margins(0, 10));
        LinearLayout top = column(12);
        top.setBackground(shape(CARD, LINE, 18));
        top.addView(label("Top trafik pelanggan", 15, TEXT, true));
        topBox = column(0);
        top.addView(topBox);
        box.addView(top, margins(0, 10));
        scroll(box);
        traffic.clear();
        fillSpinner();
    }

    private TextView speedCard(LinearLayout parent, String name, int color) {
        LinearLayout card = column(12);
        card.setBackground(shape(CARD, LINE, 18));
        card.addView(label(name, 12, color, true));
        TextView number = label("–", 22, TEXT, true);
        card.addView(number);
        parent.addView(card, new LinearLayout.LayoutParams(0, -2, 1));
        return number;
    }

    private void fillSpinner() {
        if (spinner == null || interfaces.isEmpty()) return;
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, interfaces));
        spinner.setSelection(Math.max(0, interfaces.indexOf(iface)));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int i, long id) {
                String next = interfaces.get(i);
                if (next.equals(iface)) return;
                iface = next;
                prefs.edit().putString("iface", iface).apply();
                traffic.clear();
                if (chart != null) chart.invalidate();
            }
            public void onNothingSelected(AdapterView<?> p) { }
        });
    }

    /** Daftar pelanggan dengan laju trafik terbesar, untuk halaman Bandwidth. */
    private void fillTop() {
        if (topBox == null) return;
        topBox.removeAllViews();
        List<Customer> list = new ArrayList<>(customers.values());
        list.sort((a, b) -> Double.compare(b.downRate + b.upRate, a.downRate + a.upRate));
        int n = 0;
        for (final Customer c : list) {
            if (!c.online || c.downRate < 0) continue;
            if (n == 8) break;
            if (n++ > 0) {
                View rule = new View(this);
                rule.setBackgroundColor(LINE);
                topBox.addView(rule, new LinearLayout.LayoutParams(-1, 1));
            }
            LinearLayout line = row();
            line.setPadding(0, dp(8), 0, dp(8));
            TextView name = label(c.name, 14, TEXT, true);
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView rate = label("↓ " + Customer.speed(c.downRate) + "  ↑ " + Customer.speed(c.upRate),
                    13, ACCENT, false);
            rate.setGravity(Gravity.END);
            line.addView(rate, new LinearLayout.LayoutParams(-2, -2));
            line.setOnClickListener(v -> detailPage(c.name));
            topBox.addView(line);
        }
        if (n == 0) topBox.addView(label(customers.isEmpty() ? "Belum tersambung"
                : "Belum ada pelanggan online", 13, MUTED, false));
    }

    private void openRouter() {
        Customer c = customers.get(selected);
        if (c == null || !c.online || c.ip.isEmpty()) { toast("Pelanggan sedang offline"); return; }
        String port = prefs.getString("webport", "80");
        Intent view = new Intent(Intent.ACTION_VIEW,
                Uri.parse("http://" + c.ip + (port.isEmpty() || port.equals("80") ? "" : ":" + port)));
        try {
            startActivity(new Intent(view).setPackage("com.android.chrome"));
        } catch (ActivityNotFoundException noChrome) {
            try { startActivity(view); }
            catch (ActivityNotFoundException e) { toast("Tidak ada browser"); }
        }
    }

    private void logPage() {
        logAdapter = new Adapter() {
            public int getCount() { return logs.size(); }
            public View getView(int i, View reuse, ViewGroup parent) {
                TextView t = reuse != null ? (TextView) reuse : label("", 13, TEXT, false);
                t.setPadding(dp(12), dp(8), dp(12), dp(8));
                Map<String, String> l = logs.get(i);
                String message = l.getOrDefault("message", "");
                String topics = l.getOrDefault("topics", "");
                t.setText(l.getOrDefault("time", "") + "   " + message);
                t.setTextColor(topics.contains("error") || topics.contains("critical")
                        || message.contains("failure") ? RED
                        : message.contains("disconnected") || message.contains("logged out") ? ORANGE
                        : message.contains("connected") || message.contains("logged in") ? GREEN : TEXT);
                return t;
            }
        };
        ListView list = list(logAdapter);
        padForBar(list);
        body.addView(list);
    }

    private void connectionPage() {
        int text = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        int hidden = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        LinearLayout box = column(12);

        LinearLayout router = card("MikroTik");
        EditText host = field(router, "IP MikroTik", prefs.getString("host", ""), text);
        EditText port = field(router, "Port API", prefs.getString("port", "8728"), InputType.TYPE_CLASS_NUMBER);
        EditText user = field(router, "User", prefs.getString("user", "monitor"), text);
        EditText pass = field(router, prefs.contains("pass") ? "Password (tersimpan)" : "Password", "", hidden);
        EditText web = field(router, "Port web modem pelanggan", prefs.getString("webport", "80"),
                InputType.TYPE_CLASS_NUMBER);
        TextView save = button("Simpan & konek");
        save.setOnClickListener(v -> {
            try {
                SharedPreferences.Editor e = prefs.edit()
                        .putString("host", host.getText().toString().trim())
                        .putString("port", port.getText().toString().trim())
                        .putString("user", user.getText().toString().trim())
                        .putString("webport", web.getText().toString().trim());
                String p = pass.getText().toString();
                if (!p.isEmpty()) e.putString("pass", SecretStore.encrypt(p));
                e.apply();
                worker.execute(() -> { disconnect(); previous = new HashMap<>(); });
                interfaces.clear();
                clockBase = -1;
                customers = new HashMap<>();
                logs.clear();
                error = "";
                show(0);
                toast("Tersimpan, menyambung...");
                handler.post(tick);
            } catch (Exception ex) {
                toast("Gagal menyimpan: " + ex.getMessage());
            }
        });
        router.addView(save, margins(0, 8));
        box.addView(router);

        LinearLayout olt = card("OLT Hioso");
        EditText oltHost = field(olt, "IP OLT", prefs.getString("olt", ""), text);
        EditText community = field(olt, "Community SNMP", prefs.getString("community", "public"), text);
        EditText pwr = field(olt, "Kode Power Down (lihat hasil tes)", prefs.getString("pwrcode", ""),
                InputType.TYPE_CLASS_NUMBER);
        TextView test = button("Simpan & tes");
        TextView result = label("", 13, MUTED, false);
        test.setOnClickListener(v -> {
            String ip = oltHost.getText().toString().trim(), com = community.getText().toString().trim();
            prefs.edit().putString("olt", ip).putString("community", com)
                    .putString("pwrcode", pwr.getText().toString().trim()).apply();
            result.setTextColor(MUTED);
            result.setText("Menghubungi OLT...");
            if (!ip.equals(getSharedPreferences("onu", MODE_PRIVATE).getString("ip", ""))) {
                onus = new ArrayList<>();
                oltSaved = 0;
            }
            oltBusy = true;
            oltFailed = false;
            showOltState();
            oltWorker.execute(() -> {
                String message;
                int color = GREEN;
                List<Onu> found = null;
                try {
                    message = "Tersambung: " + Snmp.get(ip, com, "1.3.6.1.2.1.1.1.0");   // sysDescr
                    runOnUiThread(() -> result.setText("Membaca redaman..."));
                    found = Onu.fetch(ip, 161, com);
                } catch (Exception ex) {
                    message = "Gagal: " + ex.getMessage();
                    color = RED;
                }
                final String m = message;
                final int col = color;
                final List<Onu> list = found;
                runOnUiThread(() -> {
                    String report = m;
                    oltBusy = false;
                    oltFailed = list == null || list.isEmpty();
                    oltAt = SystemClock.elapsedRealtime();
                    if (list != null) {
                        if (!list.isEmpty()) { onus = list; saveOnus(ip); }
                        report += "\nONU terbaca: " + list.size() + "\nAda redaman: " + withSignal(list)
                                + "\nCocok ke pelanggan: " + Onu.match(customers.values(), list) + Onu.summary(list);
                        update();
                    }
                    showOltState();
                    result.setText(report);
                    result.setTextColor(col);
                });
            });
        });
        olt.addView(test, margins(0, 8));
        olt.addView(result);
        box.addView(olt, margins(0, 10));

        scroll(box);
    }

    // ---------- Komponen tampilan ----------

    private abstract static class Adapter extends BaseAdapter {
        public Object getItem(int i) { return i; }
        public long getItemId(int i) { return i; }
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private LinearLayout column(int pad) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView label(String text, int size, int color, boolean strong) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(strong ? bold : regular);
        return t;
    }

    private TextView cell(String text, int color, boolean right, boolean strong) {
        TextView t = label(text, 14, color, strong);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(right ? Gravity.END : Gravity.START);
        t.setPadding(dp(10), dp(11), dp(10), dp(11));
        return t;
    }

    private LinearLayout.LayoutParams width(int column) {
        return column == 0 ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(dp(column == 1 ? 96 : 90), -2);
    }

    private LinearLayout.LayoutParams margins(int side, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(side), dp(top), dp(side), 0);
        return p;
    }

    private void padForBar(ViewGroup v) {
        v.setClipToPadding(false);
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), dp(92));
    }

    private void scroll(View content) {
        ScrollView s = new ScrollView(this);
        s.addView(content);
        padForBar(s);
        body.addView(s);
    }

    private GradientDrawable shape(int color, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private GradientDrawable shape(int color, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(10));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private EditText input(String hint, String value, int type) {
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(15);
        e.setTypeface(regular);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setBackground(shape(CARD, LINE, 14));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    private EditText field(LinearLayout parent, String caption, String value, int type) {
        parent.addView(label(caption, 12, MUTED, false), margins(0, 8));
        EditText e = input("", value, type);
        parent.addView(e);
        return e;
    }

    private LinearLayout card(String name) {
        LinearLayout c = column(14);
        c.setBackground(shape(CARD, LINE, 18));
        c.addView(label(name, 17, ACCENT, true));
        return c;
    }

    private TextView button(String text) {
        TextView t = label(text, 15, CARD, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(shape(ACCENT, ACCENT, 14));
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        return t;
    }

    private void section(LinearLayout box, String name) {
        TextView t = label(name, 14, ACCENT, true);
        t.setPadding(0, dp(16), 0, dp(2));
        box.addView(t);
    }

    private TextView value(LinearLayout box, String name) {
        LinearLayout line = row();
        line.setPadding(0, dp(7), 0, dp(7));
        line.addView(label(name, 14, MUTED, false), new LinearLayout.LayoutParams(dp(130), -2));
        TextView v = label("–", 14, TEXT, false);
        v.setGravity(Gravity.END);
        v.setTextIsSelectable(true);
        line.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(line);
        View rule = new View(this);
        rule.setBackgroundColor(LINE);
        box.addView(rule, new LinearLayout.LayoutParams(-1, 1));
        detail.put(name, v);
        return v;
    }

    private void set(String key, String value) {
        TextView t = detail.get(key);
        String next = value.isEmpty() ? "–" : value;
        if (!next.contentEquals(t.getText())) t.setText(next);
    }

    private ListView list(BaseAdapter adapter) {
        ListView l = new ListView(this);
        l.setAdapter(adapter);
        l.setDivider(new android.graphics.drawable.ColorDrawable(LINE));
        l.setDividerHeight(1);
        return l;
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    private void hideKeyboard() {
        View f = getCurrentFocus();
        if (f != null) ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(f.getWindowToken(), 0);
    }
}
