package com.scanner.app;

import java.util.ArrayList;
import java.util.List;

/** Pure strategy code. Candles are oldest first and must be closed. */
public final class Logic {
    public static final class Candle {
        public final long ts; public final double o, h, l, c;
        public Candle(long ts, double o, double h, double l, double c) { this.ts = ts; this.o = o; this.h = h; this.l = l; this.c = c; }
    }
    public static final class Signal {
        public int dir;          // 1 buy, -1 sell
        public int score;        // 3..5
        public double entry, stop, target;
        public long ts;
    }
    public static final class Stats {
        public int wins, losses; public double netPercent;
        public int total() { return wins + losses; }
        public double winRate() { return total() == 0 ? 0 : 100.0 * wins / total(); }
    }

    public static double ema(List<Candle> k, int n) {
        double a = 2.0 / (n + 1), e = k.get(0).c;
        for (Candle x : k) e = a * x.c + (1 - a) * e;
        return e;
    }
    public static double rsi(List<Candle> k) {
        double up = 0, down = 0;
        for (int i = 1; i < k.size(); i++) {
            double d = k.get(i).c - k.get(i - 1).c, g = Math.max(d, 0), l = Math.max(-d, 0);
            if (i <= 14) { up += g / 14; down += l / 14; }
            else { up = (up * 13 + g) / 14; down = (down * 13 + l) / 14; }
        }
        return down == 0 ? (up == 0 ? 50 : 100) : 100 - 100 / (1 + up / down);
    }
    public static double atr(List<Candle> k) {
        int from = Math.max(1, k.size() - 14); double s = 0;
        for (int i = from; i < k.size(); i++) {
            Candle x = k.get(i); double p = k.get(i - 1).c;
            s += Math.max(x.h - x.l, Math.max(Math.abs(x.h - p), Math.abs(x.l - p)));
        }
        return s / Math.max(1, k.size() - from);
    }
    /** +1 up trend, -1 down trend, 0 unclear. */
    public static int trend(List<Candle> k) {
        if (k.size() < 200) return 0;
        double c = k.get(k.size() - 1).c, fast = ema(k, 50), slow = ema(k, 200);
        if (c > fast && fast > slow) return 1;
        if (c < fast && fast < slow) return -1;
        return 0;
    }
    /** minScore: 3 = more signals, 5 = strictest. Returns null when there is no setup. */
    public static Signal analyze(List<Candle> k, int minScore) {
        if (k.size() < 210) return null;
        int dir = trend(k);
        if (dir == 0) return null;
        Candle last = k.get(k.size() - 1), prev = k.get(k.size() - 2);
        double r = rsi(k), a = atr(k), fast = ema(k, 50);
        if (a <= 0) return null;
        int score = 2; // trend: price vs EMA50, EMA50 vs EMA200
        if (dir > 0 ? r >= 45 && r <= 68 : r >= 32 && r <= 55) score++;
        if (dir > 0 ? last.c > prev.h : last.c < prev.l) score++;
        if (Math.abs(last.c - fast) <= 1.5 * a) score++;   // not over-extended
        if (score < minScore) return null;
        Signal s = new Signal();
        s.dir = dir; s.score = score; s.ts = last.ts; s.entry = last.c;
        s.stop = last.c - dir * 1.5 * a;
        s.target = last.c + dir * 3.0 * a;
        if (s.stop <= 0 || s.target <= 0) return null;
        return s;
    }
    /** Round-trip cost in percent: taker fee twice plus slippage twice (estimates). */
    public static double cost(boolean futures) { return futures ? 0.20 : 0.30; }

    public static double netPercent(Signal s, double exit, boolean futures) {
        return s.dir * (exit - s.entry) / s.entry * 100 - cost(futures);
    }
    public static double netRR(Signal s, boolean futures) {
        double win = netPercent(s, s.target, futures), loss = -netPercent(s, s.stop, futures);
        return loss <= 0 ? 0 : Math.max(0, win) / loss;
    }
    /** 0 open, 1 target, -1 stop. A candle touching both counts as a stop. */
    public static int outcome(Signal s, Candle x) {
        if (s.dir > 0 ? x.l <= s.stop : x.h >= s.stop) return -1;
        if (s.dir > 0 ? x.h >= s.target : x.l <= s.target) return 1;
        return 0;
    }
    /** One trade at a time, entry at the signal candle close. */
    public static Stats backtest(List<Candle> k, int minScore) {
        Stats st = new Stats(); Signal open = null;
        for (int i = 210; i < k.size(); i++) {
            if (open != null) {
                int o = outcome(open, k.get(i));
                if (o != 0) {
                    if (o > 0) st.wins++; else st.losses++;
                    st.netPercent += netPercent(open, o > 0 ? open.target : open.stop, false);
                    open = null;
                }
            } else open = analyze(new ArrayList<>(k.subList(Math.max(0, i - 299), i + 1)), minScore);
        }
        return st;
    }

    /** What really happened in the 24h after a call. */
    public static final class Check {
        public boolean hit, stopped; public double movePercent;
    }
    static final long DAY = 24 * 3600_000L, QUARTER = 15 * 60_000L;

    /** k is 15m candles. Returns null until the whole window is covered. */
    public static Check check(List<Candle> k, long from, int dir, double entry, double target, double stop) {
        long end = from + DAY;
        if (k.isEmpty() || k.get(0).ts > from + QUARTER || k.get(k.size() - 1).ts + QUARTER < end) return null;
        Check c = new Check(); double last = entry;
        for (Candle x : k) {
            if (x.ts < from || x.ts >= end) continue;
            last = x.c;
            if (c.hit || c.stopped) continue;
            if (stop > 0 && (dir > 0 ? x.l <= stop : x.h >= stop)) c.stopped = true;
            else if (dir > 0 ? x.h >= target : x.l <= target) c.hit = true;
        }
        c.movePercent = (last - entry) / entry * 100;
        return c;
    }
    /** Three indicators voting: -3..3. */
    public static int votes(List<Candle> k) {
        return (k.get(k.size() - 1).c > ema(k, 50) ? 1 : -1) + (ema(k, 50) > ema(k, 200) ? 1 : -1) + (rsi(k) > 50 ? 1 : -1);
    }
    /** Expected 24h move in percent (signed) from 1H candles, 0 when unclear. A rough estimate. */
    public static double forecast(List<Candle> k) {
        if (k.size() < 200) return 0;
        double c = k.get(k.size() - 1).c;
        int votes = votes(k);
        double day = atr(k) * Math.sqrt(24) / c * 100;
        return day * votes / 3.0 * 0.5;
    }

    /** 0 calm, 1 choppy, 2 unstable. Changes are 24h percents. */
    public static int mood(double btcChange, double medianMove) {
        if (Math.abs(btcChange) >= 5 || medianMove >= 7) return 2;
        if (Math.abs(btcChange) >= 2.5 || medianMove >= 3.5) return 1;
        return 0;
    }
    /** Ask for stronger signals after a bad run or in an unstable market. */
    public static int strictness(int chosen, int wins, int losses, int mood) {
        int m = chosen;
        if (wins + losses >= 10 && wins < 0.35 * (wins + losses)) m++;
        if (mood == 2) m++;
        return Math.min(5, m);
    }

    public static final class Advice {
        public boolean futures, trade; public int leverage = 1; public String why;
    }
    /** bigTrend is the higher timeframe trend; funding is the swap rate in percent. */
    public static Advice advise(Signal s, int bigTrend, boolean hasSwap, double funding) {
        Advice a = new Advice();
        double stopPct = Math.abs(s.entry - s.stop) / s.entry * 100;
        boolean crowded = s.dir * funding > 0.05;
        if (s.dir < 0) {
            if (hasSwap && bigTrend < 0 && !crowded) {
                a.trade = true; a.futures = true; a.why = "اتجاه هابط على الفريم الأكبر، والشورت محتاج عقود";
            } else a.why = "لا تفتح صفقة. لو معاك العملة فكر في البيع الفوري";
        } else if (hasSwap && bigTrend > 0 && s.score >= 5 && stopPct <= 3 && !crowded) {
            a.trade = true; a.futures = true; a.why = "إشارة قوية مع الاتجاه الأكبر ووقف قريب";
        } else if (bigTrend >= 0) {
            a.trade = true; a.why = "الشروط مش كفاية للرافعة، الفوري أأمن";
        } else a.why = "الفريم الأكبر هابط، الأفضل تستنى";
        if (a.futures) a.leverage = stopPct <= 1.5 ? 3 : 2;
        return a;
    }
    /** Position value in USDT so that hitting the stop loses about riskPct of capital. */
    public static double size(double capital, double riskPct, Signal s, Advice a) {
        double lossPct = -netPercent(s, s.stop, a.futures);
        if (lossPct <= 0) return 0;
        return Math.min(capital * riskPct / lossPct, capital * a.leverage);
    }
}
