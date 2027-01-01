package id.rznet.monitor;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Riwayat redaman dan kejadian putus, disimpan di HP: contoh redaman paling rapat tiap
 * 5 menit per pelanggan (dibuang setelah 7 hari), kejadian putus dibuang setelah 30 hari.
 * Terekam hanya selama aplikasi terbuka.
 */
final class History extends SQLiteOpenHelper {
    private static final String DB = "history";
    private final Map<String, Long> lastSignal = new HashMap<>();   // name → waktu contoh terakhir
    private long prunedAt;

    History(Context c) { super(c, DB, null, 1); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE signal (name TEXT NOT NULL, at INTEGER NOT NULL, rx REAL NOT NULL,"
                + " PRIMARY KEY (name, at))");
        db.execSQL("CREATE TABLE event (name TEXT NOT NULL, at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX event_lookup ON event (name, at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int old, int now) { }

    /** Contoh redaman beberapa pelanggan sekaligus dalam satu transaksi. */
    void recordSignals(Map<String, Double> signals) {
        if (signals.isEmpty()) return;
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Map.Entry<String, Double> s : signals.entrySet()) {
                Long at = lastSignal.get(s.getKey());
                if (at != null && now - at < 300000) continue;
                ContentValues v = new ContentValues();
                v.put("name", s.getKey());
                v.put("at", now);
                v.put("rx", s.getValue());
                db.insertWithOnConflict("signal", null, v, SQLiteDatabase.CONFLICT_IGNORE);
                lastSignal.put(s.getKey(), now);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        prune(now);
    }

    /** Satu kejadian putus: pelanggan yang tadinya online menjadi offline. */
    void recordDown(String name) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        v.put("at", System.currentTimeMillis());
        getWritableDatabase().insert("event", null, v);
    }

    /** Berapa kali putus sejak waktu tertentu. */
    int downCount(String name, long since) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM event WHERE name=? AND at>?",
                new String[]{name, String.valueOf(since)});
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    /** Rata-rata redaman per 30 menit sejak waktu tertentu, urut waktu. */
    List<double[]> signalHistory(String name, long since) {
        List<double[]> points = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT at/1800000*1800000, AVG(rx) FROM signal WHERE name=? AND at>=?"
                        + " GROUP BY 1 ORDER BY 1",
                new String[]{name, String.valueOf(since)});
        while (c.moveToNext()) points.add(new double[]{c.getLong(0), c.getDouble(1)});
        c.close();
        return points;
    }

    private void prune(long now) {
        if (now - prunedAt < 3600000) return;
        prunedAt = now;
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM signal WHERE at < ?", new Object[]{now - 7L * 86400000});
        db.execSQL("DELETE FROM event WHERE at < ?", new Object[]{now - 30L * 86400000});
    }
}
