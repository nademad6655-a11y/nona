package com.scanner.app;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

public class Scan extends Service {
    static volatile boolean running;
    private Thread worker;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("s", 0); }
    static String bar(Context c) { return prefs(c).getString("bar", "15m"); }
    static String bigBar(Context c) { String b = bar(c); return b.equals("15m") ? "1H" : b.equals("1H") ? "4H" : "1D"; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("service", "حالة الفحص", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("alerts", "الفرص والتنبيهات", NotificationManager.IMPORTANCE_HIGH));
        Notification n = note("service", "ماسح العملات شغال", "بيفحص السوق على فترات");
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);
        running = true;
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::sweep);
            worker.start();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        getSystemService(AlarmManager.class).cancel(next());
        if (worker != null) worker.interrupt();
        status("متوقف");
    }

    private PendingIntent next() {
        return PendingIntent.getForegroundService(this, 2, new Intent(this, Scan.class), PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification note(String channel, String title, String text) {
        PendingIntent p = PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, channel).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(p).setAutoCancel(true).build();
    }
    private void alert(int id, String title, String text) {
        getSystemService(NotificationManager.class).notify(id, note("alerts", title, text));
    }
    private void status(String s) { prefs(this).edit().putString("status", s).apply(); }

    /** One pass, holding the wake lock only while working, then sleep until the alarm. */
    private void sweep() {
        PowerManager.WakeLock lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scan:sweep");
        lock.acquire(10 * 60 * 1000L);
        try {
            LinkedHashMap<String, double[]> t = Okx.tickers();
            priceAlerts(t);
            track();
            after24h("log");
            after24h("fc");
            news();
            Set<String> swaps = Okx.swaps();
            int min = prefs(this).getInt("minScore", 4), done = 0;
            for (Map.Entry<String, double[]> e : t.entrySet()) {
                if (!running || done >= 60) break;
                if (e.getValue()[1] < 1e6) continue;
                status("بيفحص " + (++done) + " من 60");
                try { predict(e.getKey()); check(e.getKey(), swaps.contains(e.getKey()), min); }
                catch (InterruptedException x) { throw x; }
                catch (Exception ignored) { }
            }
            status("آخر فحص: " + Main.time(System.currentTimeMillis()));
        } catch (Exception e) {
            if (running) status("مشكلة في الاتصال، هيحاول تاني");
        } finally {
            if (lock.isHeld()) lock.release();
            if (running) getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 5 * 60 * 1000L, next());
        }
    }

    private void check(String sym, boolean hasSwap, int min) throws Exception {
        List<Logic.Candle> k = Okx.candles(sym, bar(this), 1);
        Logic.Signal s = Logic.analyze(k, min);
        if (s == null) return;
        String key = "seen" + sym + s.dir + bar(this);
        if (System.currentTimeMillis() - prefs(this).getLong(key, 0) < 4 * 3600_000L) return;
        JSONArray log = new JSONArray(prefs(this).getString("log", "[]"));
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.getJSONObject(i);
            if (o.getString("sym").equals(sym) && o.getInt("result") == 0) return;
        }
        int big = Logic.trend(Okx.candles(sym, bigBar(this), 1));
        double funding = hasSwap ? Okx.funding(sym) : 0;
        Logic.Advice a = Logic.advise(s, big, hasSwap, funding);
        JSONObject o = new JSONObject().put("sym", sym).put("dir", s.dir).put("score", s.score)
            .put("entry", s.entry).put("stop", s.stop).put("target", s.target)
            .put("time", System.currentTimeMillis()).put("candle", s.ts).put("bar", bar(this))
            .put("trade", a.trade).put("futures", a.futures).put("lev", a.leverage).put("why", a.why).put("result", 0);
        JSONArray fresh = new JSONArray().put(o);
        for (int i = 0; i < log.length() && i < 199; i++) fresh.put(log.get(i));
        prefs(this).edit().putString("log", fresh.toString()).putLong(key, System.currentTimeMillis()).apply();
        boolean on = prefs(this).getBoolean(s.dir > 0 ? "nBuy" : "nSell", true);
        boolean favOk = !prefs(this).getBoolean("nFav", false) || Main.favs(this).contains(sym);
        if (a.trade && on && favOk) alert(sym.hashCode(), (s.dir > 0 ? "شراء " : "بيع ") + sym + " - " + Main.kind(o),
            "دخول " + Main.num(s.entry) + " | هدف " + Main.num(s.target) + " | وقف " + Main.num(s.stop) + "\n" + a.why);
    }

    /** One 24h forecast per coin per day. */
    private void predict(String sym) throws Exception {
        JSONArray all = new JSONArray(prefs(this).getString("fc", "[]"));
        long now = System.currentTimeMillis();
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            if (o.getString("sym").equals(sym) && now - o.getLong("time") < 24 * 3600_000L) return;
        }
        List<Logic.Candle> k = Okx.candles(sym, "1H", 1);
        double move = Logic.forecast(k);
        if (move == 0) return;
        double price = k.get(k.size() - 1).c;
        JSONArray fresh = new JSONArray().put(new JSONObject().put("sym", sym).put("time", now)
            .put("entry", price).put("target", price * (1 + move / 100)).put("dir", move > 0 ? 1 : -1).put("strength", Math.abs(Logic.votes(k))));
        for (int i = 0; i < all.length() && i < 199; i++) fresh.put(all.get(i));
        prefs(this).edit().putString("fc", fresh.toString()).apply();
    }

    /** Record what happened once a call is 24h old. */
    private void after24h(String store) throws Exception {
        JSONArray all = new JSONArray(prefs(this).getString(store, "[]"));
        boolean changed = false;
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            long age = System.currentTimeMillis() - o.getLong("time");
            // 300 candles of 15m reach back about 75h
            if (o.has("move24") || age < 24 * 3600_000L + 15 * 60_000L || age > 72 * 3600_000L) continue;
            try {
                Logic.Check c = Logic.check(Okx.candles(o.getString("sym"), "15m", 1), o.getLong("time"),
                    o.getInt("dir"), o.getDouble("entry"), o.getDouble("target"), o.optDouble("stop", 0));
                if (c == null) continue;
                o.put("move24", c.movePercent).put("hit24", c.hit).put("stop24", c.stopped);
                changed = true;
            } catch (InterruptedException x) { throw x; }
            catch (Exception ignored) { }
        }
        if (changed) prefs(this).edit().putString(store, all.toString()).apply();
    }

    /** Close logged signals that reached target or stop. */
    private void track() throws Exception {
        JSONArray log = new JSONArray(prefs(this).getString("log", "[]"));
        Map<String, Integer> results = new HashMap<>();
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.getJSONObject(i);
            if (o.getInt("result") != 0) continue;
            Logic.Signal s = Main.signal(o);
            try {
                for (Logic.Candle x : Okx.candles(o.getString("sym"), o.getString("bar"), 1)) {
                    if (x.ts <= s.ts) continue;
                    int r = Logic.outcome(s, x);
                    if (r != 0) { results.put(o.getString("sym") + s.ts, r); break; }
                }
            } catch (InterruptedException x) { throw x; }
            catch (Exception ignored) { }
        }
        if (results.isEmpty()) return;
        for (int i = 0; i < log.length(); i++) {
            JSONObject o = log.getJSONObject(i);
            Integer r = results.get(o.getString("sym") + o.getLong("candle"));
            if (r != null) o.put("result", (int) r);
        }
        prefs(this).edit().putString("log", log.toString()).apply();
    }

    private void priceAlerts(Map<String, double[]> t) throws Exception {
        JSONObject al = new JSONObject(prefs(this).getString("priceAlerts", "{}"));
        List<String> hit = new ArrayList<>();
        for (Iterator<String> it = al.keys(); it.hasNext(); ) {
            String sym = it.next(); JSONObject o = al.getJSONObject(sym); double[] v = t.get(sym);
            if (v == null) continue;
            double price = o.getDouble("price");
            if (o.getBoolean("above") ? v[0] >= price : v[0] <= price) {
                alert(("p" + sym).hashCode(), "تنبيه سعر " + sym, "السعر وصل " + Main.num(v[0]));
                hit.add(sym);
            }
        }
        for (String s : hit) al.remove(s);
        if (!hit.isEmpty()) prefs(this).edit().putString("priceAlerts", al.toString()).apply();
    }

    /** OKX announcements (English) tagged with an Arabic risk label. */
    private void news() {
        String[][] tags = {{"delist", "⚠ شطب عملة"}, {"suspend|halt", "⚠ إيقاف مؤقت"}, {"hack|exploit|breach", "⚠ اختراق"},
            {"list", "إدراج جديد"}};
        try {
            JSONArray a = new JSONObject(Okx.read(Okx.BASE + "/api/v5/support/announcements"))
                .getJSONArray("data").getJSONObject(0).getJSONArray("details");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i); String tag = "إعلان";
                for (String[] x : tags)
                    if (Pattern.compile(x[0], Pattern.CASE_INSENSITIVE).matcher(o.getString("title")).find()) { tag = x[1]; break; }
                o.put("tag", tag);
            }
            prefs(this).edit().putString("news", a.toString()).apply();
        } catch (Exception ignored) { }
    }
}
