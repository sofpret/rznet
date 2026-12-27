package id.rznet.monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Customer> all = new ArrayList<>();
    private final List<Customer> shown = new ArrayList<>();
    private BaseAdapter adapter;
    private static final int NAVY = 0xFF14213D, BG = 0xFFF1F3F8, INK = 0xFF1C2434,
            GREY = 0xFF6B7385, GREEN = 0xFF15803D, RED = 0xFFC62828;
    private TextView status, onCount, offCount, allCount;
    private int show;
    private EditText search;
    private SharedPreferences prefs;
    private boolean loading;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("router", MODE_PRIVATE);

        LinearLayout root = column(0);
        root.setBackgroundColor(BG);

        LinearLayout header = column(16);
        header.setBackgroundColor(NAVY);
        LinearLayout bar = row();
        TextView title = label("RZNet Monitor", 20, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(action("Muat ulang", v -> refresh()));
        bar.addView(action("Atur", v -> settings()));
        header.addView(bar);
        status = label("", 13, Color.rgb(176, 190, 214));
        status.setPadding(0, dp(4), 0, dp(12));
        header.addView(status);
        LinearLayout stats = row();
        onCount = stat(stats, "Online", GREEN, 1);
        offCount = stat(stats, "Offline", RED, 2);
        allCount = stat(stats, "Semua", NAVY, 0);
        header.addView(stats);
        root.addView(header);

        search = new EditText(this);
        search.setHint("Cari nama, IP, atau MAC");
        search.setSingleLine();
        search.setTextColor(INK);
        search.setHintTextColor(GREY);
        search.setTextSize(15);
        search.setBackground(box(Color.WHITE));
        search.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(dp(12), dp(12), dp(12), dp(4));
        root.addView(search, sp);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(8));
        list.setPadding(dp(12), dp(8), dp(12), dp(12));
        list.setClipToPadding(false);
        list.setSelector(android.R.color.transparent);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        adapter = new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int i) { return shown.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View reuse, ViewGroup parent) {
                LinearLayout card = reuse instanceof LinearLayout ? (LinearLayout) reuse : column(14);
                card.removeAllViews();
                card.setBackground(box(Color.WHITE));
                Customer c = shown.get(i);
                LinearLayout top = row();
                TextView name = label(c.name, 16, INK);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                top.addView(label(c.online ? "● Online" : c.disabled ? "● Nonaktif" : "● Offline",
                        13, c.online ? GREEN : c.disabled ? GREY : RED));
                card.addView(top);
                if (!c.comment.isEmpty()) card.addView(label(c.comment, 13, GREY));
                if (c.online) card.addView(label(c.ip + "  ·  aktif " + c.uptime, 14, INK));
                else if (!c.disabled && !c.lastOut.isEmpty())
                    card.addView(label("Terakhir putus " + c.lastOut, 14, INK));
                if (!c.mac.isEmpty()) card.addView(label(c.mac, 12, GREY));
                return card;
            }
        };
        list.setAdapter(adapter);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { filter(); }
            public void afterTextChanged(Editable e) {}
        });

        if (prefs.contains("host")) refresh(); else settings();
    }

    private LinearLayout column(int dp) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int px = dp(dp);
        l.setPadding(px, px, px, px);
        return l;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView label(String text, int size, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable box(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(12));
        return g;
    }

    private TextView action(String text, View.OnClickListener click) {
        TextView t = label(text, 14, Color.WHITE);
        t.setPadding(dp(10), dp(12), dp(6), dp(12));
        t.setOnClickListener(click);
        return t;
    }

    /** Kotak angka di header, diketuk untuk menyaring daftar. */
    private TextView stat(LinearLayout parent, String caption, int color, int mode) {
        LinearLayout b = column(10);
        b.setBackground(box(Color.WHITE));
        TextView number = label("-", 24, color);
        number.setTypeface(Typeface.DEFAULT_BOLD);
        TextView name = label(caption, 12, GREY);
        b.addView(number);
        b.addView(name);
        b.setOnClickListener(v -> {
            show = mode;
            for (int i = 0; i < parent.getChildCount(); i++)
                parent.getChildAt(i).setAlpha(parent.getChildAt(i) == v ? 1f : 0.65f);
            filter();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(dp(3), 0, dp(3), 0);
        parent.addView(b, p);
        return number;
    }

    private EditText field(LinearLayout form, String hint, String value, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setText(value);
        form.addView(e);
        return e;
    }

    private void settings() {
        LinearLayout form = column(16);
        int text = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        EditText host = field(form, "IP MikroTik", prefs.getString("host", ""), text);
        EditText port = field(form, "Port API", prefs.getString("port", "8728"), InputType.TYPE_CLASS_NUMBER);
        EditText user = field(form, "User", prefs.getString("user", "monitor"), text);
        EditText pass = field(form, prefs.contains("pass") ? "Password (kosongkan jika tetap)" : "Password",
                "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("Pengaturan MikroTik")
                .setView(form)
                .setPositiveButton("Simpan", (d, w) -> {
                    try {
                        SharedPreferences.Editor e = prefs.edit()
                                .putString("host", host.getText().toString().trim())
                                .putString("port", port.getText().toString().trim())
                                .putString("user", user.getText().toString().trim());
                        String p = pass.getText().toString();
                        if (!p.isEmpty()) e.putString("pass", SecretStore.encrypt(p));
                        e.apply();
                        refresh();
                    } catch (Exception ex) {
                        status.setText("Gagal menyimpan: " + ex.getMessage());
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        status.setText("Menghubungi MikroTik...");
        worker.execute(() -> {
            try (RouterOsApi api = new RouterOsApi()) {
                api.connect(prefs.getString("host", ""), Integer.parseInt(prefs.getString("port", "8728")));
                String stored = prefs.getString("pass", "");
                api.login(prefs.getString("user", ""), stored.isEmpty() ? "" : SecretStore.decrypt(stored));
                List<Customer> result = Customer.merge(
                        api.print("/ppp/secret/print",
                                "=.proplist=name,comment,disabled,last-caller-id,last-logged-out"),
                        api.print("/ppp/active/print", "=.proplist=name,address,uptime,caller-id"));
                runOnUiThread(() -> {
                    loading = false;
                    all.clear();
                    all.addAll(result);
                    int on = 0;
                    for (Customer c : all) if (c.online) on++;
                    onCount.setText(String.valueOf(on));
                    offCount.setText(String.valueOf(all.size() - on));
                    allCount.setText(String.valueOf(all.size()));
                    status.setText("Diperbarui " + new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date()));
                    filter();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    loading = false;
                    status.setText("Gagal: " + ex.getMessage());
                });
            }
        });
    }

    private void filter() {
        String q = search.getText().toString().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Customer c : all)
            if ((show == 0 || (show == 1) == c.online)
                    && (c.name + " " + c.comment + " " + c.ip + " " + c.mac).toLowerCase(Locale.ROOT).contains(q))
                shown.add(c);
        adapter.notifyDataSetChanged();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
