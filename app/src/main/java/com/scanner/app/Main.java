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
    private LinearLayout list, chips, nav; private TextView status, toggle; private EditText search; private ScrollView scroll;
    private int chip, limit = 40; private TextView banner;
    private long fetched;
    private final Map<String, TextView[]> rows = new HashMap<>();
    private final Live live = new Live((sym, last, vol, open) -> h.post(() -> apply(sym, last, vol, open)));
    private final Map<String, android.graphics.Bitmap> icons = new HashMap<>();
    private final Set<String> asked = new HashSet<>();
    private final java.util.concurrent.ExecutorService loader = java.util.concurrent.Executors.newFixedThreadPool(3);
    private int tab; private Map<String, double[]> prices = new LinkedHashMap<>(); private boolean loading;
    private String shown = "";
    private final Runnable tick = new Runnable() { public void run() {
        if (prices.isEmpty() || System.currentTimeMillis() - fetched > 60_000) fetch();
        refresh(); live.watch(rows.keySet()); h.postDelayed(this, 3000); } };

    /** Update one row in place so scrolling and taps are not disturbed. */
    private void apply(String sym, double last, double vol, double open) {
        double[] v = prices.get(sym);
        if (v == null) return;
        v[0] = last; v[1] = vol; v[2] = open;
        TextView[] r = rows.get(sym);
        if (r == null) return;
        r[0].setText(line(v));
        double c = change(v);
        r[1].setText(String.format(Locale.US, "%+.2f%%", c));
        r[1].setBackground(round(c >= 0 ? 0xFF25A750 : 0xFFCA3F64, 12));
    }
    private static String line(double[] v) { return num(v[0]) + String.format(Locale.US, "  حجم %.1fM", v[1] / 1e6); }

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

    private static final String[] TABS = {"السوق", "صعود", "هبوط", "الفرص", "إعدادات", "أخبار"};
    private static final String[] ICONS = {"◉", "▲", "▼", "★", "⚙", "✉"};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        LinearLayout root = column(); root.setBackgroundColor(BG); root.setFitsSystemWindows(true); root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView title = bold("ماسح العملات", 26, GOLD); title.setPadding(dp(16), dp(10), dp(16), dp(8)); root.addView(title);
        banner = bold("", 14, TEXT); banner.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2); bp.setMargins(dp(14), 0, dp(14), dp(8)); root.addView(banner, bp);
        LinearLayout panel = column(); panel.setBackground(round(CARD, 16)); panel.setPadding(dp(14), dp(10), dp(14), dp(14));
        status = bold("", 16, MUTED); panel.addView(status);
        toggle = bold("", 18, BG); toggle.setGravity(Gravity.CENTER); toggle.setPadding(0, dp(13), 0, dp(13));
        toggle.setOnClickListener(v -> {
            if (Scan.running) { Scan.running = false; stopService(new Intent(this, Scan.class)); }
            else { startForegroundService(new Intent(this, Scan.class)); Scan.running = true; }
            paintToggle();
        });
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2); tp.topMargin = dp(8); panel.addView(toggle, tp);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2); pp.setMargins(dp(14), 0, dp(14), dp(4)); root.addView(panel, pp);
        search = new EditText(this); search.setHint("ابحث عن عملة (BTC)"); search.setSingleLine(true); search.setTextColor(TEXT); search.setHintTextColor(MUTED);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            public void onTextChanged(CharSequence s, int a, int c, int d) { }
            public void afterTextChanged(android.text.Editable e) { redraw(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2); sp.setMargins(dp(14), 0, dp(14), 0); root.addView(search, sp);
        chips = row(); chips.setPadding(dp(10), dp(4), dp(10), dp(4)); root.addView(chips);
        list = column(); scroll = new ScrollView(this); scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView warn = text("تنبيهات فنية وليست نصيحة مالية. العقود بالرافعة عالية الخطورة.", 10, MUTED); warn.setGravity(Gravity.CENTER); root.addView(warn);
        nav = row();
        for (int i = 0; i < TABS.length; i++) {
            final int n = i;
            TextView t = text(ICONS[i] + "\n" + TABS[i], 12, MUTED); t.setGravity(Gravity.CENTER); t.setPadding(0, dp(6), 0, dp(8));
            t.setOnClickListener(v -> { tab = n; chip = 0; limit = 40; scroll.scrollTo(0, 0); redraw(); });
            nav.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(nav);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 0);
    }
    @Override protected void onResume() { super.onResume(); redraw(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); live.close(); }
    @Override protected void onDestroy() { super.onDestroy(); loader.shutdownNow(); }

    private void fetch() {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            try { Map<String, double[]> t = Okx.tickers(); h.post(() -> { prices = t; fetched = System.currentTimeMillis(); refresh(); live.watch(rows.keySet()); }); }
            catch (Exception ignored) { }
            finally { h.post(() -> loading = false); }
        }).start();
    }
    private void redraw() { shown = ""; refresh(); }
    private void paintToggle() {
        toggle.setText(Scan.running ? "إيقاف الفحص" : "ابدأ الفحص");
        toggle.setBackground(round(Scan.running ? 0xFFC93C5F : GOLD, 14));
    }

    /** Rebuild the list only when what it shows changed. */
    private void refresh() {
        SharedPreferences p = Scan.prefs(this);
        status.setText("● " + (Scan.running ? p.getString("status", "") : "متوقف"));
        status.setTextColor(Scan.running ? GREEN : MUTED);
        paintToggle();
        paintBanner(p);
        String q = search.getText().toString().trim().toUpperCase(Locale.US);
        String key = tab + "|" + chip + "|" + limit + q + p.getString("log", "").hashCode() + "," + p.getString("fc", "").hashCode()
            + "," + p.getString("news", "").hashCode() + (tab < 4 ? String.valueOf(System.identityHashCode(prices)) : "");
        if (key.equals(shown)) return;
        shown = key;
        for (int i = 0; i < nav.getChildCount(); i++) ((TextView) nav.getChildAt(i)).setTextColor(i == tab ? TEXT : MUTED);
        search.setVisibility(tab < 3 ? View.VISIBLE : View.GONE);
        chips.removeAllViews();
        rows.clear();
        list.removeAllViews();
        try {
            if (tab == 0) market(q);
            else if (tab < 3) forecasts(q, tab == 1 ? 1 : -1);
            else if (tab == 3) { chipRow("الكل", "شراء", "بيع", "فوري", "عقود", "الأداء"); if (chip == 5) performance(); else signals(); }
            else if (tab == 4) settings();
            else news();
        } catch (JSONException e) { add("تعذر عرض البيانات", MUTED); }
    }
    private void paintBanner(SharedPreferences p) {
        if (prices.isEmpty()) { banner.setVisibility(View.GONE); return; }
        double[] m = Scan.summary(prices);
        int mood = (int) m[0], color = mood == 0 ? GREEN : mood == 1 ? GOLD : RED;
        String[] names = {"🟢 السوق هادي ومناسب للتداول", "🟡 السوق متذبذب، خلي بالك", "🔴 السوق غير مستقر، الأفضل تستنى"};
        String s = names[mood] + String.format(Locale.US, "\nBTC %+.1f%%  •  صاعدة %.0f%%  •  متوسط الحركة %.1f%%", m[1], m[3], m[2]);
        String key = p.getString("aiKey", "");
        if (!key.isEmpty() && System.currentTimeMillis() - p.getLong("aiTime", 0) < 2 * 3600_000L)
            s += "\n🤖 " + p.getString("aiMood", "") + "  (" + time(p.getLong("aiTime", 0)) + ")";
        else if (!key.isEmpty()) s += "\n🤖 " + (p.getString("aiError", "").isEmpty() ? "رأي الذكاء الاصطناعي بيظهر بعد الفحص" : p.getString("aiError", ""));
        else s += "\nتقييم حسابي (ضيف مفتاح الذكاء الاصطناعي من الإعدادات)";
        banner.setText(s); banner.setVisibility(View.VISIBLE);
        android.graphics.drawable.GradientDrawable g = round(CARD, 14); g.setStroke(dp(1), color); banner.setBackground(g);
    }
    private void chipRow(String... names) {
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            TextView t = bold(names[i], 13, i == chip ? TEXT : MUTED); t.setGravity(Gravity.CENTER); t.setPadding(0, dp(9), 0, dp(9));
            if (i == chip) t.setBackground(round(0xFF2A2F37, 12));
            t.setOnClickListener(v -> { chip = n; limit = 40; redraw(); });
            chips.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
    }

    private static double change(double[] v) { return v[2] > 0 ? (v[0] / v[2] - 1) * 100 : 0; }
    private Map<String, JSONObject> latest() throws JSONException {
        Map<String, JSONObject> m = new LinkedHashMap<>();
        JSONArray a = new JSONArray(Scan.prefs(this).getString("fc", "[]"));
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            if (!m.containsKey(o.getString("sym"))) m.put(o.getString("sym"), o);
        }
        return m;
    }

    private void market(String q) throws JSONException {
        chipRow("الكل", "المفضلة", "الأعلى صعوداً", "الأعلى هبوطاً");
        if (prices.isEmpty()) { add("بيحمل الأسعار...", MUTED); return; }
        Set<String> f = favs(this);
        Map<String, JSONObject> fc = latest();
        int up = 0, down = 0;
        List<String> syms = new ArrayList<>();
        for (Map.Entry<String, double[]> e : prices.entrySet()) {
            double c = change(e.getValue());
            if (c > 0) up++; else if (c < 0) down++;
            if (e.getKey().contains(q) && (chip != 1 || f.contains(e.getKey()))) syms.add(e.getKey());
        }
        if (chip >= 2) {
            int side = chip == 2 ? -1 : 1;
            Collections.sort(syms, (x, y) -> side * Double.compare(change(prices.get(x)), change(prices.get(y))));
        }
        LinearLayout count = row();
        TextView a = bold("▲ صاعدة " + up, 15, GREEN), b = bold("▼ هابطة " + down, 15, RED);
        a.setGravity(Gravity.CENTER); b.setGravity(Gravity.CENTER);
        count.addView(a, new LinearLayout.LayoutParams(0, -2, 1f)); count.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        list.addView(count);
        for (int i = 0; i < syms.size() && i < limit; i++) coin(syms.get(i), fc.get(syms.get(i)));
        more(syms.size());
        if (syms.isEmpty()) add(chip == 1 ? "دوس على أي عملة وضيفها للمفضلة" : "مفيش نتيجة", MUTED);
    }
    private void forecasts(String q, int side) throws JSONException {
        Map<String, JSONObject> fc = latest();
        JSONArray all = new JSONArray(Scan.prefs(this).getString("fc", "[]"));
        int done = 0, right = 0;
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            if (o.getInt("dir") != side || !o.has("move24")) continue;
            done++; if (side * o.getDouble("move24") > 0) right++;
        }
        add((side > 0 ? "المتوقع صعودها" : "المتوقع هبوطها") + " خلال ٢٤ ساعة\n🟢 قوي  🟡 متوسط (حسب اتفاق المؤشرات، مش نسبة مضمونة)"
            + (done == 0 ? "" : "\nالتوقعات اللي اتحققت: " + right + " من " + done), MUTED);
        List<JSONObject> rows = new ArrayList<>();
        for (JSONObject o : fc.values()) if (o.getInt("dir") == side && o.getString("sym").contains(q)) rows.add(o);
        Collections.sort(rows, (x, y) -> y.optInt("strength") - x.optInt("strength"));
        for (int i = 0; i < rows.size() && i < limit; i++) {
            coin(rows.get(i).getString("sym"), rows.get(i));
            box(rows.get(i), prices.get(rows.get(i).getString("sym")));
        }
        more(rows.size());
        if (rows.isEmpty()) add("دوس «ابدأ الفحص» واستنى شوية", MUTED);
    }
    private void more(int total) {
        if (total <= limit) return;
        TextView t = bold("عرض المزيد (" + (total - limit) + ")", 15, GOLD); t.setGravity(Gravity.CENTER); t.setPadding(0, dp(14), 0, dp(14));
        t.setOnClickListener(v -> { limit += 40; redraw(); }); list.addView(t);
    }
    private void coin(String sym, JSONObject fc) throws JSONException {
        double[] v = prices.get(sym);
        LinearLayout r = row(); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(dp(14), dp(11), dp(14), dp(11));
        r.addView(icon(sym));
        LinearLayout mid = column(); mid.setPadding(dp(10), 0, dp(6), 0);
        mid.addView(bold(sym + (favs(this).contains(sym) ? " ★" : ""), 17, TEXT));
        TextView price = v == null ? null : text(line(v), 13, TEXT);
        if (price != null) mid.addView(price);
        if (fc != null) {
            int d = fc.getInt("dir");
            double move = Math.abs(fc.getDouble("target") / fc.getDouble("entry") - 1) * 100;
            mid.addView(bold((fc.optInt("strength") >= 3 ? "🟢" : "🟡") + " ٢٤س: " + (d > 0 ? "▲ صعود " : "▼ هبوط ")
                + String.format(Locale.US, "~%.1f%%", move), 12, d > 0 ? GREEN : RED));
        }
        r.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        if (v != null) {
            double c = change(v);
            TextView badge = bold(String.format(Locale.US, "%+.2f%%", c), 15, Color.WHITE); badge.setGravity(Gravity.CENTER);
            badge.setPadding(0, dp(9), 0, dp(9)); badge.setBackground(round(c >= 0 ? 0xFF25A750 : 0xFFCA3F64, 12));
            r.addView(badge, new LinearLayout.LayoutParams(dp(86), -2));
            rows.put(sym, new TextView[]{price, badge});
        }
        r.setOnClickListener(x -> menu(sym, null));
        list.addView(r);
    }
    private View icon(String sym) {
        FrameLayout f = new FrameLayout(this);
        TextView letter = bold(sym.substring(0, 1), 16, Color.WHITE); letter.setGravity(Gravity.CENTER);
        letter.setBackground(round(Color.HSVToColor(new float[]{Math.abs(sym.hashCode() % 360), .6f, .55f}), 18));
        f.addView(letter, new FrameLayout.LayoutParams(dp(36), dp(36)));
        android.graphics.Bitmap bmp = icons.get(sym);
        if (bmp != null) {
            ImageView i = new ImageView(this); i.setImageBitmap(bmp); letter.setVisibility(View.INVISIBLE);
            f.addView(i, new FrameLayout.LayoutParams(dp(36), dp(36)));
        } else if (asked.add(sym)) loader.execute(() -> {
            try {
                java.net.URLConnection c = new java.net.URL("https://raw.githubusercontent.com/spothq/cryptocurrency-icons/master/128/color/"
                    + sym.toLowerCase(Locale.US) + ".png").openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(10000);
                android.graphics.Bitmap got = android.graphics.BitmapFactory.decodeStream(c.getInputStream());
                if (got != null) h.post(() -> { icons.put(sym, got); redraw(); });
            } catch (Exception ignored) { }
        });
        return f;
    }

    private void signals() throws JSONException {
        JSONArray a = new JSONArray(Scan.prefs(this).getString("log", "[]"));
        int n = 0;
        for (int i = 0; i < a.length() && n < limit; i++) {
            JSONObject o = a.getJSONObject(i); Logic.Signal s = signal(o); String sym = o.getString("sym");
            boolean trade = o.getBoolean("trade"), fut = o.getBoolean("futures");
            if (chip == 1 && s.dir < 0 || chip == 2 && s.dir > 0 || chip == 3 && (!trade || fut) || chip == 4 && !fut) continue;
            n++;
            int r = o.getInt("result"); double[] now = prices.get(sym);
            LinearLayout top = row(); top.setGravity(Gravity.CENTER_VERTICAL); top.addView(icon(sym));
            LinearLayout name = column(); name.setPadding(dp(10), 0, dp(10), 0);
            name.addView(bold(sym + " / USDT", 17, TEXT));
            name.addView(bold((s.dir > 0 ? "▲ شراء" : "▼ بيع") + "  •  " + kind(o) + (r > 0 ? "  ✅" : r < 0 ? "  ❌" : ""), 13, s.dir > 0 ? GREEN : RED));
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout c = column(); c.setBackground(round(CARD, 16)); c.setPadding(dp(12), dp(12), dp(12), dp(10));
            c.addView(top);
            c.addView(text(o.getString("why"), 13, MUTED));
            LinearLayout cells = row();
            cell(cells, "الدخول", num(s.entry), TEXT);
            cell(cells, String.format(Locale.US, "الهدف +%.2f%%", Math.abs(s.target / s.entry - 1) * 100), num(s.target), GREEN);
            cell(cells, String.format(Locale.US, "الوقف -%.2f%%", Math.abs(s.stop / s.entry - 1) * 100), num(s.stop), RED);
            c.addView(cells);
            c.addView(text(String.format(Locale.US, "عائد/مخاطرة %.2f", Logic.netRR(s, fut)) + "  •  قوة " + s.score + "/5"
                + (now != null ? "  •  الآن " + num(now[0]) : "") + "\n" + time(o.getLong("time")), 11, MUTED));
            c.setOnClickListener(v -> menu(sym, o));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(12), dp(6), dp(12), dp(4)); list.addView(c, p);
            box(o, now);
        }
        if (n == 0) add("لسه مفيش فرص قوية", MUTED);
        else if (n == limit) more(a.length());
    }
    private void cell(LinearLayout parent, String label, String value, int color) {
        LinearLayout c = column();
        TextView a = text(label, 11, MUTED), b = bold(value, 14, color); a.setGravity(Gravity.CENTER); b.setGravity(Gravity.CENTER);
        c.addView(a); c.addView(b); parent.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));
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
            card(o.getString("tag") + "  •  " + o.optString("src") + "  •  " + time(o.optLong("ts")),
                o.has("ar") ? o.getString("ar") : o.getString("title"), GOLD, v -> open(url));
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
        list.addView(button(p.getString("aiKey", "").isEmpty() ? "إضافة مفتاح الذكاء الاصطناعي (Gemini)" : "تغيير أو مسح مفتاح الذكاء الاصطناعي", v -> aiKey()));
        list.addView(button("احصل على مفتاح مجاني", v -> open("https://aistudio.google.com/apikey")));
        list.addView(button("امسح سجل الفرص", v -> p.edit().remove("log").apply()));
    }

    private void menu(String sym, JSONObject o) {
        boolean fav = favs(this).contains(sym);
        String[] items = {"شارت", "اختبار على البيانات القديمة", "تنبيه سعر", "حجم الصفقة", fav ? "شيل من المفضلة" : "ضيف للمفضلة", "افتح فوري في OKX", "افتح العقود في OKX", "اسأل الذكاء الاصطناعي"};
        new AlertDialog.Builder(this).setTitle(sym).setItems(items, (d, i) -> {
            if (i == 0) chart(sym, o);
            else if (i == 1) backtest(sym);
            else if (i == 2) priceAlert(sym);
            else if (i == 3) size(o);
            else if (i == 4) { Set<String> f = favs(this); if (!f.remove(sym)) f.add(sym); Scan.prefs(this).edit().putStringSet("favs", f).apply(); shown = ""; refresh(); }
            else if (i == 5) open("https://www.okx.com/trade-spot/" + sym.toLowerCase(Locale.US) + "-usdt");
            else if (i == 6) open("https://www.okx.com/trade-swap/" + sym.toLowerCase(Locale.US) + "-usdt-swap");
            else startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "حلل عملة " + sym + " على OKX، وابحث عن آخر أخبارها، واذكر المخاطر."), "ابعت لتطبيق الذكاء الاصطناعي"));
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

    private void aiKey() {
        EditText e = new EditText(this); e.setSingleLine(true); e.setHint("الصق المفتاح هنا");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("مفتاح Gemini").setView(e)
            .setPositiveButton("حفظ", (d, w) -> {
                Scan.prefs(this).edit().putString("aiKey", e.getText().toString().trim()).putLong("aiTime", 0).putString("aiError", "").apply(); redraw(); })
            .setNegativeButton("مسح", (d, w) -> { Scan.prefs(this).edit().remove("aiKey").remove("aiMood").apply(); redraw(); })
            .show();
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
        if (url.startsWith("https://www.okx.com/trade-")) try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.okinc.okex.gp")); return;
        } catch (ActivityNotFoundException ignored) { }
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
    private void add(String s, int color) { TextView t = text(s, 13, color); t.setPadding(dp(16), dp(8), dp(16), dp(8)); list.addView(t); }
    private TextView bold(String s, int size, int color) { TextView t = text(s, size, color); t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); return t; }
    private android.graphics.drawable.GradientDrawable round(int color, int radius) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    private void card(String head, String body, int color, View.OnClickListener l) {
        LinearLayout c = column(); c.setBackground(round(CARD, 16)); c.setPadding(dp(8), dp(8), dp(8), dp(8)); c.addView(text(head, 16, color)); c.addView(text(body, 13, TEXT));
        if (l != null) c.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(8), dp(4), dp(8), dp(4)); list.addView(c, p);
    }
    private void option(String label, String key, boolean def) {
        Switch s = new Switch(this); s.setText(label); s.setTextColor(TEXT); s.setPadding(dp(12), dp(10), dp(12), dp(10));
        s.setChecked(Scan.prefs(this).getBoolean(key, def)); s.setOnCheckedChangeListener((v, on) -> Scan.prefs(this).edit().putBoolean(key, on).apply()); list.addView(s);
    }
}
