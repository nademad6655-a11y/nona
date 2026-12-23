package com.scanner.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.List;

/** Candlestick chart with entry, target and stop lines. */
final class Chart extends View {
    private final List<Logic.Candle> k; private final Logic.Signal s;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    Chart(Context c, List<Logic.Candle> all, Logic.Signal s) {
        super(c); this.k = all.subList(Math.max(0, all.size() - 60), all.size()); this.s = s;
    }
    @Override protected void onDraw(Canvas c) {
        if (k.isEmpty()) return;
        double lo = k.get(0).l, hi = k.get(0).h;
        for (Logic.Candle x : k) { lo = Math.min(lo, x.l); hi = Math.max(hi, x.h); }
        if (s != null) { lo = Math.min(lo, Math.min(s.stop, s.target)); hi = Math.max(hi, Math.max(s.stop, s.target)); }
        if (hi <= lo) return;
        float w = getWidth() / (float) k.size();
        for (int i = 0; i < k.size(); i++) {
            Logic.Candle x = k.get(i); float m = (i + .5f) * w;
            p.setColor(x.c >= x.o ? Main.GREEN : Main.RED); p.setStrokeWidth(2);
            c.drawLine(m, y(x.h, lo, hi), m, y(x.l, lo, hi), p);
            p.setStrokeWidth(w * .7f);
            c.drawLine(m, y(x.o, lo, hi), m, y(x.c, lo, hi) + 1, p);
        }
        if (s != null) { line(c, s.entry, "دخول", Color.WHITE, lo, hi); line(c, s.target, "هدف", Main.GREEN, lo, hi); line(c, s.stop, "وقف", Main.RED, lo, hi); }
    }
    private float y(double v, double lo, double hi) { return (float) (20 + (hi - v) / (hi - lo) * (getHeight() - 40)); }
    private void line(Canvas c, double v, String name, int color, double lo, double hi) {
        p.setColor(color); p.setStrokeWidth(2); p.setTextSize(28);
        c.drawLine(0, y(v, lo, hi), getWidth(), y(v, lo, hi), p);
        c.drawText(name + " " + Main.num(v), 8, y(v, lo, hi) - 6, p);
    }
}
