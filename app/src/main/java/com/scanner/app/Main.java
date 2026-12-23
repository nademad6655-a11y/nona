package com.scanner.app;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.math.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;

public class Main extends Activity {
    static final int GREEN = 0xFF2EBD85, RED = 0xFFF6465D, TEXT = 0xFFEAECEF, MUTED = 0xFF848E9C, GOLD = 0xFFF0B90B, BG = 0xFF0B0E11, CARD = 0xFF151A21;
    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout list; private TextView status; private EditText search;
    private int tab; private Map<String, double[]> prices = new LinkedHashMap<>(); private boolean loading;
    private String shown = "";
    private final Runnable tick = new Runnable() { public void run() { fetch(); refresh(); h.postDelayed(this, 5000); } };

    static String num(double v) { return new BigDecimal(v).round(new MathContext(6)).stripTrailingZeros().toPlainString(); }
    static String time(long t) {
        SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm", Locale.US); f.setTimeZone(TimeZone.getTimeZone("Africa/Cairo")); return f.format(new Date(t));
    }
    static Set<String> favs(Context c) { return new HashSet<>(Scan.prefs(c).getStringSet("favs", new HashSet<>())); }
    static String kind(JSONObject o) {
        if (!o.optBoolean("trade")) return "بدون صفقة";
        return o.optBoolean("futures") ? "عقود آجلة " + o.optInt("lev") + "x" : "تداول فوري";
    }
    static Logic.Signal signal(JSONObject o) throws JSONException {
        Logic.Signal s = new Logic.Signal();
        s.dir = o.getInt("dir"); s.score = o.getInt("score"); s.entry = o.getDouble("entry");
        s.stop = o.getDouble("stop"); s.target = o.getDouble("target"); s.ts = o.getLong("candle");
        return s;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        LinearLayout root = column(); root.setBackgroundColor(BG); root.setFitsSystemWindows(true); root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout top = row();
        top.addView(button("ابدأ", v -> startForegroundService(new Intent(this, Scan.class))));
        top.addView(button("إيقاف", v -> stopService(new Intent(this, Scan.class))));
        root.addView(top);
        status = text("", 13, MUTED); root.addView(status);
        LinearLayout tabs = row();
        String[] names = {"الفرص", "السوق", "الأداء", "أخبار", "إعدادات", "توقعات"};
        for (int i = 0; i < names.length; i++) { final int n = i; tabs.addView(button(names[i], v -> { tab = n; shown = ""; search.setVisibility(n == 1 ? View.VISIBLE : View.GONE); refresh(); })); }
        root.addView(tabs);
        search = new EditText(this); search.setHint("ابحث (BTC)"); search.setSingleLine(true); search.setTextColor(TEXT); search.setHintTextColor(MUTED);
        search.setVisibility(View.GONE); root.addView(search);
        list = column(); ScrollView sv = new ScrollView(this); sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(text("تنبيهات فنية وليست نصيحة مالية. العقود بالرافعة ممكن تخسرك رأس المال.", 11, MUTED));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 0);
    }
    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void fetch() {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            try { Map<String, double[]> t = Okx.tickers(); h.post(() -> { prices = t; refresh(); }); }
            catch (Exception ignored) { }
            finally { h.post(() -> loading = false); }
        }).start();
    }

    /** Rebuild the list only when what it shows changed. */
    private void refresh() {
        SharedPreferences p = Scan.prefs(this);
        status.setText(p.getString("status", "متوقف"));
        String q = search.getText().toString().trim().toUpperCase(Locale.US);
        String key = tab + q + p.getString("log", "") + p.getString("fc", "") + p.getString("news", "") + (tab < 2 || tab == 5 ? String.valueOf(System.identityHashCode(prices)) : "");
        if (key.equals(shown)) return;
        shown = key;
        list.removeAllViews();
        try {
            if (tab == 0) signals(); else if (tab == 1) market(q); else if (tab == 2) performance(); else if (tab == 3) news(); else if (tab == 4) settings(); else forecasts();
        } catch (JSONException e) { add("تعذر عرض البيانات", MUTED); }
    }

    private void signals() throws JSONException {
        JSONArray a = new JSONArray(Scan.prefs(this).getString("log", "[]"));
        if (a.length() == 0) add("لسه مفيش فرص. دوس «ابدأ» واستنى", MUTED);
        for (int i = 0; i < a.length() && i < 50; i++) {
            JSONObject o = a.getJSONObject(i); Logic.Signal s = signal(o); String sym = o.getString("sym");
            int r = o.getInt("result"); double[] now = prices.get(sym);
            String head = (s.dir > 0 ? "▲ شراء " : "▼ بيع ") + sym + "  •  " + kind(o) + (r > 0 ? "  ✅ الهدف" : r < 0 ? "  ❌ الوقف" : "");
            String body = o.getString("why") + "\nدخول " + num(s.entry) + " | هدف " + num(s.target) + " | وقف " + num(s.stop)
                + String.format(Locale.US, "\nعائد/مخاطرة بعد العمولة %.2f", Logic.netRR(s, o.getBoolean("futures")))
                + "  •  قوة " + s.score + "/5" + (now != null ? "\nالآن " + num(now[0]) : "") + "  •  " + time(o.getLong("time"));
            card(head, body, s.dir > 0 ? GREEN : RED, v -> menu(sym, o));
            box(o, now);
        }
    }
    private void forecasts() throws JSONException {
        JSONArray a = new JSONArray(Scan.prefs(this).getString("fc", "[]"));
        int done = 0, right = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            if (!o.has("move24")) continue;
            done++; if (o.getInt("dir") * o.getDouble("move24") > 0) right++;
        }
        add(done == 0 ? "لسه مفيش توقع عدى عليه ٢٤ ساعة" : "الاتجاه طلع صح في " + right + " من " + done, TEXT);
        for (int i = 0; i < a.length() && i < 80; i++) {
            JSONObject o = a.getJSONObject(i); String sym = o.getString("sym"); int dir = o.getInt("dir");
            card((dir > 0 ? "▲ " : "▼ ") + sym, "السعر وقت التوقع " + num(o.getDouble("entry")) + "  •  " + time(o.getLong("time")),
                dir > 0 ? GREEN : RED, v -> menu(sym, null));
            box(o, prices.get(sym));
        }
    }
    /** Small result box: expected move, real move and the gap between them. */
    private void box(JSONObject o, double[] now) throws JSONException {
        double entry = o.getDouble("entry"), expected = (o.getDouble("target") - entry) / entry * 100;
        int dir = o.getInt("dir"), color = GOLD;
        String state; double real;
        if (o.has("move24")) {
            real = o.getDouble("move24");
            if (o.getBoolean("hit24")) { state = "✅ حصلت"; color = GREEN; }
            else if (o.getBoolean("stop24")) { state = "❌ ما حصلتش (ضرب الوقف)"; color = RED; }
            else if (dir * real > 0) state = "🟡 الاتجاه صح بس ما وصلتش للهدف";
            else { state = "❌ ما حصلتش"; color = RED; }
        } else if (System.currentTimeMillis() - o.getLong("time") < 24 * 3600_000L) {
            if (now == null) return;
            real = (now[0] - entry) / entry * 100; state = "⏳ لسه ما عداش ٢٤ ساعة";
        } else { add("مفيش بيانات للنتيجة", MUTED); return; }
        TextView t = text(state + String.format(Locale.US, "\nالمتوقع %+.2f%%  |  %s %+.2f%%  |  الفرق %.2f%%",
            expected, o.has("move24") ? "بعد ٢٤س" : "دلوقتي", real, Math.abs(expected - real)), 12, color);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(BG); g.setStroke(dp(1), color); g.setCornerRadius(dp(8));
        t.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMargins(dp(16), 0, dp(16), dp(8)); list.addView(t, p);
    }
    private void market(String q) {
        Set<String> f = favs(this);
        List<String> syms = new ArrayList<>(prices.keySet());
        Collections.sort(syms, (x, y) -> Boolean.compare(f.contains(y), f.contains(x)));
        if (syms.isEmpty()) add("بيحمل الأسعار...", MUTED);
        int n = 0;
        for (String sym : syms) {
            if (!sym.contains(q)) continue;
            if (++n > 80) break;
            card(sym + (f.contains(sym) ? " ★" : ""), num(prices.get(sym)[0]) + " USDT", TEXT, v -> menu(sym, null));
        }
    }
    private void performance() throws JSONException {
        JSONArray a = new JSONArray(Scan.prefs(this).getString("log", "[]"));
        String[] names = {"شراء فوري", "عقود لونج", "عقود شورت"};
        int[] win = new int[3], loss = new int[3]; double[] net = new double[3]; int open = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            if (!o.getBoolean("trade")) continue;
            int r = o.getInt("result");
            if (r == 0) { open++; continue; }
            Logic.Signal s = signal(o); boolean fut = o.getBoolean("futures");
            int t = !fut ? 0 : s.dir > 0 ? 1 : 2;
            if (r > 0) win[t]++; else loss[t]++;
            net[t] += Logic.netPercent(s, r > 0 ? s.target : s.stop, fut);
        }
        add("صفقات مفتوحة: " + open, TEXT);
        for (int t = 0; t < 3; t++) {
            int n = win[t] + loss[t];
            card(names[t], n == 0 ? "لسه مفيش نتايج" : String.format(Locale.US, "نجاح %.0f%% من %d صفقة\nالصافي %+.2f%% (من غير رافعة)", 100.0 * win[t] / n, n, net[t]), TEXT, null);
        }
    }
    private void news() throws JSONException {
        JSONArray a = new JSONArray(Scan.prefs(this).getString("news", "[]"));
        if (a.length() == 0) add("مفيش أخبار لسه، شغّل الفحص", MUTED);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i); String url = o.getString("url");
            card(o.getString("tag"), o.getString("title"), GOLD, v -> open(url));
        }
    }
    private void settings() {
        SharedPreferences p = Scan.prefs(this);
        option("إشعارات الشراء", "nBuy", true); option("إشعارات البيع", "nSell", true); option("المفضلة فقط", "nFav", false);
        list.addView(button("الفريم: " + Scan.bar(this), v -> {
            String b = Scan.bar(this); p.edit().putString("bar", b.equals("15m") ? "1H" : b.equals("1H") ? "4H" : "15m").apply(); shown = ""; refresh(); }));
        int min = p.getInt("minScore", 4);
        list.addView(button("الحساسية: " + (min == 3 ? "عالية (إشارات أكتر)" : min == 4 ? "متوسطة" : "صارمة"), v -> {
            p.edit().putInt("minScore", min == 5 ? 3 : min + 1).apply(); shown = ""; refresh(); }));
        list.addView(button("رأس المال: " + num(p.getFloat("capital", 100)) + " USDT", v -> ask("رأس المال USDT", x -> p.edit().putFloat("capital", (float) x).apply())));
        list.addView(button("المخاطرة للصفقة: " + num(p.getFloat("risk", 1)) + "%", v -> ask("النسبة % (من 0.1 لـ 5)", x -> p.edit().putFloat("risk", (float) Math.max(.1, Math.min(5, x))).apply())));
        list.addView(button("امسح سجل الفرص", v -> p.edit().remove("log").apply()));
    }

    private void menu(String sym, JSONObject o) {
        boolean fav = favs(this).contains(sym);
        String[] items = {"شارت", "اختبار على البيانات القديمة", "تنبيه سعر", "حجم الصفقة", fav ? "شيل من المفضلة" : "ضيف للمفضلة", "افتح فوري في OKX", "افتح العقود في OKX"};
        new AlertDialog.Builder(this).setTitle(sym).setItems(items, (d, i) -> {
            if (i == 0) chart(sym, o);
            else if (i == 1) backtest(sym);
            else if (i == 2) priceAlert(sym);
            else if (i == 3) size(o);
            else if (i == 4) { Set<String> f = favs(this); if (!f.remove(sym)) f.add(sym); Scan.prefs(this).edit().putStringSet("favs", f).apply(); shown = ""; refresh(); }
            else if (i == 5) open("https://www.okx.com/trade-spot/" + sym.toLowerCase(Locale.US) + "-usdt");
            else open("https://www.okx.com/trade-swap/" + sym.toLowerCase(Locale.US) + "-usdt-swap");
        }).show();
    }
    private void chart(String sym, JSONObject o) {
        String bar = o != null ? o.optString("bar") : Scan.bar(this);
        new Thread(() -> {
            try {
                List<Logic.Candle> k = Okx.candles(sym, bar, 1);
                Logic.Signal s = o != null ? signal(o) : null;
                h.post(() -> {
                    Chart c = new Chart(this, k, s); c.setBackgroundColor(BG); c.setMinimumHeight(dp(360));
                    FrameLayout box = new FrameLayout(this); box.addView(c, new FrameLayout.LayoutParams(-1, dp(360)));
                    show(sym + " " + bar, null, box);
                });
            } catch (Exception e) { h.post(() -> toast("تعذر تحميل الشارت")); }
        }).start();
    }
    private void backtest(String sym) {
        toast("بيختبر، استنى شوية...");
        String bar = Scan.bar(this); int min = Scan.prefs(this).getInt("minScore", 4);
        new Thread(() -> {
            try {
                List<Logic.Candle> k = Okx.candles(sym, bar, 12);
                Logic.Stats s = Logic.backtest(k, min);
                String m = s.total() == 0 ? "مفيش صفقات في الفترة دي" : String.format(Locale.US, "صفقات: %d\nنجاح: %.0f%%\nالصافي بعد العمولة: %+.2f%%", s.total(), s.winRate(), s.netPercent);
                h.post(() -> show("اختبار " + sym + " " + bar, m + "\nعلى " + k.size() + " شمعة (فترة قصيرة، مش ضمان)", null));
            } catch (Exception e) { h.post(() -> toast("تعذر الاختبار")); }
        }).start();
    }
    private void priceAlert(String sym) {
        double[] now = prices.get(sym);
        if (now == null) { toast("استنى تحميل السعر"); return; }
        ask("نبهني لما سعر " + sym + " يوصل", x -> {
            try {
                JSONObject al = new JSONObject(Scan.prefs(this).getString("priceAlerts", "{}"));
                al.put(sym, new JSONObject().put("price", x).put("above", x > now[0]));
                Scan.prefs(this).edit().putString("priceAlerts", al.toString()).apply();
                toast("تمام. لازم الفحص يكون شغال");
            } catch (JSONException e) { toast("تعذر الحفظ"); }
        });
    }
    private void size(JSONObject o) {
        if (o == null || !o.optBoolean("trade")) { toast("اختار فرصة من تبويب الفرص"); return; }
        try {
            Logic.Signal s = signal(o); Logic.Advice a = new Logic.Advice();
            a.futures = o.getBoolean("futures"); a.leverage = o.getInt("lev");
            SharedPreferences p = Scan.prefs(this);
            double v = Logic.size(p.getFloat("capital", 100), p.getFloat("risk", 1), s, a);
            show("حجم الصفقة", "قيمة المركز: " + num(v) + " USDT" + (a.futures ? "\nالهامش: " + num(v / a.leverage) + " USDT بعزل (Isolated)" : ""), null);
        } catch (JSONException e) { toast("تعذر الحساب"); }
    }

    private interface Num { void take(double v); }
    private void ask(String title, Num done) {
        EditText e = new EditText(this); e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        new AlertDialog.Builder(this).setTitle(title).setView(e).setPositiveButton("حفظ", (d, w) -> {
            try { double v = Double.parseDouble(e.getText().toString()); if (v > 0) { done.take(v); shown = ""; refresh(); } }
            catch (NumberFormatException x) { toast("رقم غير صحيح"); }
        }).show();
    }
    private void show(String title, String msg, View v) {
        if (isFinishing()) return;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(title).setPositiveButton("تمام", null);
        if (msg != null) b.setMessage(msg);
        if (v != null) b.setView(v);
        b.show();
    }
    private void open(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (ActivityNotFoundException e) { toast("مفيش متصفح"); }
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { return new LinearLayout(this); }
    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setPadding(dp(10), dp(4), dp(10), dp(4)); return t;
    }
    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this); b.setText(s); b.setOnClickListener(l); b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f)); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, -2, 1f)); return b;
    }
    private void add(String s, int color) { list.addView(text(s, 15, color)); }
    private void card(String head, String body, int color, View.OnClickListener l) {
        LinearLayout c = column(); c.setBackgroundColor(CARD); c.addView(text(head, 16, color)); c.addView(text(body, 13, TEXT));
        if (l != null) c.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(8), dp(4), dp(8), dp(4)); list.addView(c, p);
    }
    private void option(String label, String key, boolean def) {
        Switch s = new Switch(this); s.setText(label); s.setTextColor(TEXT); s.setPadding(dp(12), dp(10), dp(12), dp(10));
        s.setChecked(Scan.prefs(this).getBoolean(key, def)); s.setOnCheckedChangeListener((v, on) -> Scan.prefs(this).edit().putBoolean(key, on).apply()); list.addView(s);
    }
}
