package com.scanner.app;

import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.*;

/** OKX public ticker stream for the coins currently on screen only. */
final class Live {
    interface Tick { void price(String sym, double last, double volume, double open); }

    private final OkHttpClient client = new OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build();
    private final Tick tick;
    private final Set<String> wanted = new HashSet<>(), active = new HashSet<>();
    private WebSocket socket;
    private boolean open;

    Live(Tick tick) { this.tick = tick; }

    synchronized void watch(Collection<String> syms) {
        wanted.clear(); wanted.addAll(syms);
        if (wanted.isEmpty()) { close(); return; }
        if (socket == null) connect(); else if (open) sync();
    }
    synchronized void close() {
        if (socket != null) socket.close(1000, null);
        socket = null; open = false; active.clear();
    }
    private void connect() {
        socket = client.newWebSocket(new Request.Builder().url("wss://ws.okx.com:8443/ws/v5/public").build(), new WebSocketListener() {
            @Override public void onOpen(WebSocket s, Response r) {
                synchronized (Live.this) { if (s != socket) return; open = true; sync(); }
            }
            @Override public void onMessage(WebSocket s, String text) {
                try {
                    JSONArray data = new JSONObject(text).optJSONArray("data");
                    if (data == null) return;
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject o = data.getJSONObject(i);
                        tick.price(o.getString("instId").replace("-USDT", ""), o.getDouble("last"),
                            o.optDouble("volCcy24h", 0), o.optDouble("open24h", 0));
                    }
                } catch (JSONException ignored) { }
            }
            @Override public void onClosed(WebSocket s, int code, String reason) { dropped(s); }
            @Override public void onFailure(WebSocket s, Throwable t, Response r) { dropped(s); }
        });
    }
    private synchronized void dropped(WebSocket s) {
        if (s == socket) { socket = null; open = false; active.clear(); } // the next watch() reconnects
    }
    private void sync() {
        Set<String> add = new HashSet<>(wanted), remove = new HashSet<>(active);
        add.removeAll(active); remove.removeAll(wanted);
        send("unsubscribe", remove); send("subscribe", add);
        active.clear(); active.addAll(wanted);
    }
    private void send(String op, Set<String> syms) {
        if (syms.isEmpty()) return;
        try {
            JSONArray args = new JSONArray();
            for (String s : syms) args.put(new JSONObject().put("channel", "tickers").put("instId", s + "-USDT"));
            socket.send(new JSONObject().put("op", op).put("args", args).toString());
        } catch (JSONException ignored) { }
    }
}
