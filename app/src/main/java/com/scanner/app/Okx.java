package com.scanner.app;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

/** OKX public market data only: no keys, no orders. */
final class Okx {
    static final String BASE = "https://www.okx.com";

    static String read(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            StringBuilder b = new StringBuilder(); String line;
            while ((line = r.readLine()) != null) b.append(line).append('\n');
            return b.toString();
        } finally { c.disconnect(); }
    }
    static JSONArray data(String path) throws Exception {
        Thread.sleep(150); // stay under public rate limits
        JSONObject o = new JSONObject(read(BASE + path));
        if (!"0".equals(o.optString("code"))) throw new IOException("OKX " + o.optString("code"));
        return o.getJSONArray("data");
    }
    /** symbol (BTC) -> {last, quote volume 24h, price 24h ago}, top by volume first. */
    static LinkedHashMap<String, double[]> tickers() throws Exception {
        JSONArray a = data("/api/v5/market/tickers?instType=SPOT");
        List<Object[]> rows = new ArrayList<>();
        List<String> stable = Arrays.asList("USDC", "FDUSD", "TUSD", "USDP", "DAI", "EUR", "USD1", "USDE", "USDG", "PYUSD", "RLUSD");
        for (int i = 0; i < a.length(); i++) {
            JSONObject t = a.getJSONObject(i);
            String id = t.getString("instId");
            if (!id.endsWith("-USDT")) continue;
            String sym = id.substring(0, id.length() - 5);
            double last = t.optDouble("last", 0), vol = t.optDouble("volCcy24h", 0), open = t.optDouble("open24h", 0);
            if (!stable.contains(sym) && last > 0) rows.add(new Object[]{sym, new double[]{last, vol, open}});
        }
        Collections.sort(rows, (x, y) -> Double.compare(((double[]) y[1])[1], ((double[]) x[1])[1]));
        LinkedHashMap<String, double[]> m = new LinkedHashMap<>();
        for (Object[] r : rows) m.put((String) r[0], (double[]) r[1]);
        return m;
    }
    /** Closed candles only, oldest first. pages > 1 loads older history. */
    static List<Logic.Candle> candles(String sym, String bar, int pages) throws Exception {
        String id = URLEncoder.encode(sym + "-USDT", "UTF-8");
        List<Logic.Candle> out = new ArrayList<>();
        String after = "";
        for (int p = 0; p < pages; p++) {
            String path = p == 0 ? "/api/v5/market/candles?limit=300" : "/api/v5/market/history-candles?limit=100&after=" + after;
            JSONArray a = data(path + "&instId=" + id + "&bar=" + bar);
            if (a.length() == 0) break;
            for (int i = 0; i < a.length(); i++) {
                JSONArray r = a.getJSONArray(i);
                after = r.getString(0);
                if (!"1".equals(r.getString(8))) continue;
                out.add(new Logic.Candle(r.getLong(0), r.getDouble(1), r.getDouble(2), r.getDouble(3), r.getDouble(4)));
            }
        }
        Collections.reverse(out);
        return out;
    }
    static Set<String> swaps() throws Exception {
        JSONArray a = data("/api/v5/market/tickers?instType=SWAP");
        Set<String> s = new HashSet<>();
        for (int i = 0; i < a.length(); i++) {
            String id = a.getJSONObject(i).getString("instId");
            if (id.endsWith("-USDT-SWAP")) s.add(id.substring(0, id.length() - 10));
        }
        return s;
    }
    static double funding(String sym) throws Exception {
        JSONArray a = data("/api/v5/public/funding-rate?instId=" + URLEncoder.encode(sym + "-USDT-SWAP", "UTF-8"));
        return a.getJSONObject(0).getDouble("fundingRate") * 100;
    }
}
