package com.kadi.nikokadi;

import android.content.Context;
import android.net.wifi.WifiManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Finds other phones running Niko Kadi on the same Wi-Fi or hotspot.
 * Every 1.5 s each phone broadcasts its open rooms on UDP port 47800 and listens for the others,
 * so friends can join without typing an IP address.
 *
 * Ideas from BSAT's LAN pairing:
 * - a phone that hears another answers it directly as well, so a router that drops
 *   broadcasts in one direction still lets both phones find each other;
 * - typing a code asks the network "who has room ABCD?" and the phone with it answers at once;
 * - only home-network addresses count, and mobile-data and VPN connections are never used;
 * - when nothing is found, the app can say why (no Wi-Fi, a VPN on, or nobody heard).
 */
final class LanBeacon {
    static final int PORT = 47800;
    private static final long GONE_MS = 5000;
    /** Mobile data (carriers hand out private 10.x addresses there too) and VPN tunnels. */
    private static final String[] NOT_LAN = {"rmnet", "ccmni", "pdp", "clat", "v4-", "seth", "dummy",
            "ppp", "tun", "tap", "ipsec", "wg", "utun"};
    private static final String[] VPN = {"tun", "tap", "ipsec", "wg", "ppp"};

    private static final class Phone {
        String ip;
        int port;
        JSONArray rooms;
        long seen;
    }

    private final String id = UUID.randomUUID().toString().substring(0, 12);
    private final int serverPort;
    private final Supplier<JSONArray> myRooms;
    private final Map<String, Phone> phones = new HashMap<>();
    private final Map<String, Long> answered = new HashMap<>();
    private volatile long heard;
    private final WifiManager.MulticastLock lock;
    private DatagramSocket socket;
    private volatile boolean live;

    LanBeacon(Context context, int serverPort, Supplier<JSONArray> myRooms) {
        this.serverPort = serverPort;
        this.myRooms = myRooms;
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock l = null;
        if (wifi != null) {
            l = wifi.createMulticastLock("nikokadi");
            l.setReferenceCounted(false);
        }
        lock = l;
    }

    void start() {
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.setBroadcast(true);
            s.bind(new InetSocketAddress(PORT));
            socket = s;
        } catch (Exception e) {
            return; // no discovery; typing the code still works on this phone's own rooms
        }
        if (lock != null) lock.acquire();
        live = true;
        Thread listen = new Thread(this::listen, "kadi-beacon-in");
        listen.setDaemon(true);
        listen.start();
        Thread shout = new Thread(this::shout, "kadi-beacon-out");
        shout.setDaemon(true);
        shout.start();
    }

    void stop() {
        live = false;
        if (socket != null) socket.close();
        if (lock != null && lock.isHeld()) lock.release();
    }

    /** Rooms open on other phones nearby, each with the address to reach it. */
    JSONArray nearby() {
        JSONArray out = new JSONArray();
        long now = System.currentTimeMillis();
        synchronized (phones) {
            phones.values().removeIf(p -> now - p.seen > GONE_MS);
            for (Phone p : phones.values()) {
                for (int i = 0; i < p.rooms.length(); i++) {
                    JSONObject r = p.rooms.optJSONObject(i);
                    if (r == null) continue;
                    try {
                        out.put(new JSONObject(r.toString()).put("ip", p.ip).put("port", p.port));
                    } catch (JSONException ignored) {
                    }
                }
            }
        }
        return out;
    }

    private void listen() {
        byte[] buf = new byte[8192];
        while (live) {
            try {
                DatagramPacket pk = new DatagramPacket(buf, buf.length);
                socket.receive(pk);
                InetAddress from = pk.getAddress();
                if (!isPrivate(from)) continue;
                JSONObject m = new JSONObject(new String(pk.getData(), 0, pk.getLength(), StandardCharsets.UTF_8));
                if (!"nikokadi".equals(m.optString("app")) || id.equals(m.optString("id"))) continue;
                heard = System.currentTimeMillis();
                if ("q".equals(m.optString("t"))) {
                    // "who has room ABCD?": answer straight away, and straight to the asker
                    String code = m.optString("code");
                    JSONArray mine = myRooms.get();
                    for (int i = 0; i < mine.length(); i++) {
                        JSONObject r = mine.optJSONObject(i);
                        if (r != null && code.equals(r.optString("code"))) {
                            send(hello(true), from);
                            break;
                        }
                    }
                    continue;
                }
                if (m.optInt("r") != 1) answer(m.optString("id"), from);
                int port = m.optInt("port");
                JSONArray rooms = m.optJSONArray("rooms");
                if (port <= 0 || port > 65535 || rooms == null || rooms.length() > 50) continue;
                Phone p = new Phone();
                p.ip = from.getHostAddress();
                p.port = port;
                p.rooms = rooms;
                p.seen = System.currentTimeMillis();
                synchronized (phones) {
                    phones.put(m.optString("id"), p);
                }
            } catch (Exception e) {
                if (!live) return;
            }
        }
    }

    private void shout() {
        while (live) {
            try {
                byte[] msg = hello(false);
                for (InetAddress to : targets()) send(msg, to);
            } catch (Exception ignored) {
            }
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Asks every phone nearby whether it has room [code]; the one that does answers at once. */
    void ask(String code) {
        if (!live) return;
        try {
            byte[] q = new JSONObject().put("app", "nikokadi").put("v", 1).put("t", "q")
                    .put("id", id).put("code", code).toString().getBytes(StandardCharsets.UTF_8);
            for (InetAddress to : targets()) send(q, to);
        } catch (Exception ignored) {
        }
    }

    /** What the app can say when no room is found: on a home network or hotspot, a VPN on, anything heard. */
    JSONObject status() {
        JSONObject o = new JSONObject();
        boolean lan = false, vpn = false;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName().toLowerCase(Locale.ROOT);
                boolean hasAddress = false;
                for (InterfaceAddress a : ni.getInterfaceAddresses()) {
                    hasAddress = true;
                    if (lanName(name) && isPrivate(a.getAddress())) lan = true;
                }
                if (hasAddress && startsWithAny(name, VPN)) vpn = true;
            }
        } catch (Exception ignored) {
        }
        try {
            o.put("lan", lan).put("vpn", vpn).put("on", live)
                    .put("heard", heard > 0 && System.currentTimeMillis() - heard < 10000);
        } catch (JSONException ignored) {
        }
        return o;
    }

    private byte[] hello(boolean reply) throws JSONException {
        JSONObject m = new JSONObject()
                .put("app", "nikokadi").put("v", 1).put("id", id)
                .put("port", serverPort).put("rooms", myRooms.get());
        if (reply) m.put("r", 1);
        return m.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Answers a phone we heard, directly, at most once a second per phone. */
    private void answer(String phone, InetAddress to) {
        long now = System.currentTimeMillis();
        synchronized (answered) {
            Long last = answered.get(phone);
            if (last != null && now - last < 1000) return;
            answered.put(phone, now);
            if (answered.size() > 64) answered.values().removeIf(t -> now - t > GONE_MS);
        }
        try {
            send(hello(true), to);
        } catch (JSONException ignored) {
        }
    }

    private void send(byte[] msg, InetAddress to) {
        DatagramSocket s = socket;
        if (s == null) return;
        try {
            s.send(new DatagramPacket(msg, msg.length, to, PORT));
        } catch (Exception ignored) {
        }
    }

    /** The broadcast address of every Wi-Fi, hotspot or wired network this phone is on. */
    private static Set<InetAddress> targets() {
        Set<InetAddress> out = new LinkedHashSet<>();
        try {
            out.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || !lanName(ni.getName().toLowerCase(Locale.ROOT))) continue;
                for (InterfaceAddress a : ni.getInterfaceAddresses()) {
                    if (a.getBroadcast() != null && isPrivate(a.getAddress())) out.add(a.getBroadcast());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static boolean lanName(String name) {
        return !startsWithAny(name, NOT_LAN);
    }

    private static boolean startsWithAny(String s, String[] prefixes) {
        for (String p : prefixes) if (s.startsWith(p)) return true;
        return false;
    }

    /** 10.x, 172.16-31.x and 192.168.x: phones on the same Wi-Fi or hotspot. */
    private static boolean isPrivate(InetAddress a) {
        byte[] b = a.getAddress();
        if (b.length != 4) return false;
        int x = b[0] & 255, y = b[1] & 255;
        return x == 10 || (x == 172 && y >= 16 && y <= 31) || (x == 192 && y == 168);
    }
}
