package com.kadi.nikokadi;

import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Wi-Fi game server, ported from kadi_lan.py.
 * GET /      serves the game page.
 * POST /sync relays each player's presence to everyone in the same 4-letter room.
 *            With "wait": the room version the caller already has, the answer is held
 *            (up to 2.5 s) until something in the room changes, so moves arrive at once.
 */
final class KadiServer {
    private static final int[] PORTS = {8000, 8001, 8080, 8765, 0};
    private static final double PEER_TIMEOUT_S = 6;
    private static final int MAX_ROOMS = 50, MAX_PEERS = 12, MAX_BODY = 16000;
    private static final long WAIT_MS = 2500;

    private static final class Peer {
        double seen;
        JSONObject presence;
        String last = "";
    }

    private final byte[] page;
    private final AssetManager assets;
    private final Map<String, byte[]> cards = new HashMap<>();
    private final Map<String, LinkedHashMap<String, Peer>> rooms = new HashMap<>();
    /** Bumped whenever anything in a room changes; waiting requests wake on it. */
    private final Map<String, Long> versions = new HashMap<>();
    // a waiting request holds a thread, and each player may have one waiting and one sending
    private final ExecutorService pool = Executors.newFixedThreadPool(64);
    private ServerSocket socket;
    private volatile LanBeacon beacon;

    void setBeacon(LanBeacon b) {
        beacon = b;
    }

    KadiServer(AssetManager assets) throws IOException {
        this.assets = assets;
        try (InputStream in = assets.open("index.html")) {
            page = readAll(in);
        }
    }

    /** Starts listening and returns the port. */
    int start() throws IOException {
        IOException last = null;
        for (int port : PORTS) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(port));
                socket = s;
                break;
            } catch (IOException e) {
                last = e;
            }
        }
        if (socket == null) throw last;
        Thread t = new Thread(this::acceptLoop, "kadi-server");
        t.setDaemon(true);
        t.start();
        return socket.getLocalPort();
    }

    void stop() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                pool.execute(() -> handle(client));
            } catch (IOException e) {
                if (socket.isClosed()) return;
            } catch (RuntimeException e) {
                return; // pool shut down
            }
        }
    }

    // ---------- HTTP ----------

    private void handle(Socket client) {
        try (Socket c = client) {
            c.setSoTimeout(10000);
            InputStream in = c.getInputStream();
            OutputStream out = c.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], path = parts[1];

            int length = 0;
            for (int i = 0; i < 100; i++) {
                String h = readLine(in);
                if (h == null || h.isEmpty()) break;
                int colon = h.indexOf(':');
                if (colon > 0 && h.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    try {
                        length = Integer.parseInt(h.substring(colon + 1).trim());
                    } catch (NumberFormatException e) {
                        length = -1;
                    }
                }
            }

            if (method.equals("GET")) {
                String p = path.split("\\?")[0];
                byte[] img;
                if (p.equals("/")) {
                    reply(out, 200, page, "text/html; charset=utf-8");
                } else if (p.equals("/lan")) {
                    // /lan?code=ABCD also asks the phones nearby for that room
                    String q = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
                    String code = q.matches("code=[A-Z]{4}") ? q.substring(5) : null;
                    reply(out, 200, lan(code).getBytes(StandardCharsets.UTF_8), "application/json");
                } else if (p.matches("/cards/[A-Za-z0-9]{2,4}\\.png") && (img = card(p.substring(1))) != null) {
                    reply(out, 200, img, "image/png");
                } else {
                    reply(out, 404, "Not found".getBytes(StandardCharsets.UTF_8), "text/plain");
                }
            } else if (method.equals("OPTIONS")) {
                reply(out, 204, new byte[0], "text/plain");
            } else if (method.equals("POST")) {
                byte[] answer;
                try {
                    if (!path.equals("/sync") || length <= 0 || length >= MAX_BODY) {
                        throw new IllegalArgumentException();
                    }
                    byte[] body = readExactly(in, length);
                    answer = sync(new JSONObject(new String(body, StandardCharsets.UTF_8)))
                            .getBytes(StandardCharsets.UTF_8);
                } catch (IllegalArgumentException | JSONException e) {
                    reply(out, 400, "{}".getBytes(StandardCharsets.UTF_8), "application/json");
                    return;
                }
                reply(out, 200, answer, "application/json");
            } else {
                reply(out, 405, new byte[0], "text/plain");
            }
        } catch (IOException ignored) {
        }
    }

    private static void reply(OutputStream out, int code, byte[] body, String kind) throws IOException {
        String head = "HTTP/1.0 " + code + " " + (code < 300 ? "OK" : "Error") + "\r\n"
                + "Content-Type: " + kind + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                // the app on another phone joins rooms here, from its own page
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    // ---------- rooms (same rules as kadi_lan.py) ----------

    private String sync(JSONObject msg) {
        Object room = msg.opt("room"), key = msg.opt("key");
        Object presence = msg.has("presence") ? msg.opt("presence") : new JSONObject();
        if (!(room instanceof String) || ((String) room).length() != 4
                || !(key instanceof String) || ((String) key).length() < 8
                || !(presence instanceof JSONObject)) {
            throw new IllegalArgumentException();
        }
        // players only ever see this hash, so nobody can move for somebody else
        String me = sha256((String) key).substring(0, 12);
        double now = System.currentTimeMillis() / 1000.0;

        synchronized (rooms) {
            for (Iterator<Map.Entry<String, LinkedHashMap<String, Peer>>> r = rooms.entrySet().iterator(); r.hasNext(); ) {
                Map.Entry<String, LinkedHashMap<String, Peer>> e = r.next();
                if (e.getValue().values().removeIf(p -> now - p.seen > PEER_TIMEOUT_S)) bump(e.getKey());
                if (e.getValue().isEmpty()) {
                    r.remove();
                    versions.remove(e.getKey());
                }
            }
            if (msg.optBoolean("leave", false)) {
                LinkedHashMap<String, Peer> peers = rooms.get(room);
                if (peers != null && peers.remove(me) != null) bump((String) room);
                return "{\"peers\":[]}";
            }
            LinkedHashMap<String, Peer> peers = rooms.get(room);
            if ((peers == null && rooms.size() >= MAX_ROOMS)
                    || (peers != null && !peers.containsKey(me) && peers.size() >= MAX_PEERS)) {
                throw new IllegalArgumentException();
            }
            if (peers == null) {
                peers = new LinkedHashMap<>();
                rooms.put((String) room, peers);
            }
            Peer mine = peers.get(me);
            if (mine == null) {
                mine = new Peer();
                peers.put(me, mine);
            }
            mine.seen = now;
            mine.presence = (JSONObject) presence;
            String text = presence.toString();
            if (!text.equals(mine.last)) {
                mine.last = text;
                bump((String) room);
            }

            // hold the answer until the room changes, if the caller already has this version
            Object wait = msg.opt("wait");
            if (wait instanceof Number) {
                long until = System.currentTimeMillis() + WAIT_MS;
                long left;
                while (version((String) room) == ((Number) wait).longValue()
                        && (left = until - System.currentTimeMillis()) > 0) {
                    try {
                        rooms.wait(left);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                peers = rooms.get(room);
                if (peers == null) return "{\"peers\":[]}";
            }

            try {
                JSONArray list = new JSONArray();
                for (Map.Entry<String, Peer> e : new ArrayList<>(peers.entrySet())) {
                    list.put(new JSONObject()
                            .put("peer", e.getKey())
                            .put("sameTab", e.getKey().equals(me))
                            .put("presence", e.getValue().presence));
                }
                return new JSONObject().put("peers", list).put("ver", version((String) room)).toString();
            } catch (JSONException e) {
                throw new IllegalArgumentException(e);
            }
        }
    }

    /** Call holding the rooms lock. */
    private void bump(String room) {
        versions.merge(room, 1L, Long::sum);
        rooms.notifyAll();
    }

    private long version(String room) {
        Long v = versions.get(room);
        return v == null ? 0 : v;
    }

    // ---------- rooms for the Wi-Fi beacon ----------

    /** This phone's open rooms: code, who opened it, how many are in, and whether a game is on. */
    JSONArray myRooms() {
        JSONArray out = new JSONArray();
        double now = System.currentTimeMillis() / 1000.0;
        synchronized (rooms) {
            for (Map.Entry<String, LinkedHashMap<String, Peer>> r : rooms.entrySet()) {
                String host = "", phase = "lobby";
                int people = 0;
                for (Peer p : r.getValue().values()) {
                    if (now - p.seen > PEER_TIMEOUT_S || p.presence == null) continue;
                    String n = p.presence.optString("n", "");
                    if (n.isEmpty()) continue;
                    if (people++ == 0) host = n.length() > 12 ? n.substring(0, 12) : n;
                    JSONObject g = p.presence.optJSONObject("g");
                    if (g != null && "play".equals(g.optString("phase"))) phase = "play";
                    else if (g != null && "over".equals(g.optString("phase"))) phase = "play";
                }
                if (people == 0) continue;
                try {
                    out.put(new JSONObject().put("code", r.getKey()).put("host", host)
                            .put("people", people).put("phase", phase));
                } catch (JSONException ignored) {
                }
            }
        }
        return out;
    }

    /** Rooms on this phone (ip "") and on phones nearby; with a code, waits up to 1.5 s for that room. */
    private String lan(String code) {
        LanBeacon b0 = beacon;
        if (code != null && b0 != null && !lan(null).contains("\"code\":\"" + code + "\"")) {
            for (int i = 0; i < 6; i++) {
                if (i % 2 == 0) b0.ask(code);
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    break;
                }
                if (lan(null).contains("\"code\":\"" + code + "\"")) break;
            }
        }
        JSONArray all = myRooms();
        for (int i = 0; i < all.length(); i++) {
            try {
                all.getJSONObject(i).put("ip", "").put("port", socket.getLocalPort());
            } catch (JSONException ignored) {
            }
        }
        LanBeacon b = beacon;
        if (b != null) {
            JSONArray more = b.nearby();
            for (int i = 0; i < more.length(); i++) all.put(more.opt(i));
        }
        try {
            JSONObject o = new JSONObject().put("rooms", all);
            if (b != null) o.put("net", b.status());
            return o.toString();
        } catch (JSONException e) {
            return "{\"rooms\":[]}";
        }
    }

    // ---------- helpers ----------

    /** A card image from assets/cards, or null if there is none. */
    private byte[] card(String name) {
        synchronized (cards) {
            if (cards.containsKey(name)) return cards.get(name);
            byte[] data = null;
            try (InputStream in = assets.open(name)) {
                data = readAll(in);
            } catch (IOException ignored) {
            }
            cards.put(name, data);
            return data;
        }
    }

    private static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') line.write(b);
            if (line.size() > 8192) throw new IOException("Line too long");
        }
        if (b == -1 && line.size() == 0) return null;
        return line.toString("ISO-8859-1");
    }

    private static byte[] readExactly(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new IOException("Body ended early");
            off += r;
        }
        return buf;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
        return out.toByteArray();
    }
}
