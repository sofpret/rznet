package id.rznet.monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Customer> all = new ArrayList<>();
    private final List<Customer> shown = new ArrayList<>();
    private BaseAdapter adapter;
    private TextView status;
    private EditText search;
    private SharedPreferences prefs;
    private boolean loading;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("router", MODE_PRIVATE);

        LinearLayout root = column(12);
        status = new TextView(this);
        status.setTextSize(16);
        search = new EditText(this);
        search.setHint("Cari nama, IP, atau MAC");
        search.setSingleLine();
        ListView list = new ListView(this);
        root.addView(status);
        root.addView(search);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        adapter = new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int i) { return shown.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View reuse, ViewGroup parent) {
                TextView t = reuse instanceof TextView ? (TextView) reuse : new TextView(MainActivity.this);
                Customer c = shown.get(i);
                StringBuilder s = new StringBuilder(c.online ? "● " : "○ ").append(c.name);
                if (!c.comment.isEmpty()) s.append(" (").append(c.comment).append(')');
                if (c.online) s.append("\n").append(c.ip).append("  ·  ").append(c.uptime);
                else if (c.disabled) s.append("\nDinonaktifkan");
                else if (!c.lastOut.isEmpty()) s.append("\nTerakhir putus: ").append(c.lastOut);
                if (!c.mac.isEmpty()) s.append("\nMAC: ").append(c.mac);
                t.setText(s);
                t.setTextColor(c.online ? Color.rgb(27, 120, 50) : Color.rgb(183, 28, 28));
                t.setPadding(8, 20, 8, 20);
                return t;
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

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "Muat ulang").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, 2, 1, "Pengaturan");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) refresh(); else settings();
        return true;
    }

    private LinearLayout column(int dp) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int px = (int) (dp * getResources().getDisplayMetrics().density);
        l.setPadding(px, px, px, px);
        return l;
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
                    status.setText("Online " + on + "  ·  Offline " + (all.size() - on)
                            + "  ·  Total " + all.size());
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
            if ((c.name + " " + c.comment + " " + c.ip + " " + c.mac).toLowerCase(Locale.ROOT).contains(q))
                shown.add(c);
        adapter.notifyDataSetChanged();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
