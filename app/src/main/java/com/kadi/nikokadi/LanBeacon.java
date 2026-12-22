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
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Finds other phones running Niko Kadi on the same Wi-Fi or hotspot.
 * Every 1.5 s each phone broadcasts its open rooms on UDP port 47800 and listens for the others,
 * so friends can join without typing an IP address.
 */
final class LanBeacon {
    static final int PORT = 47800;
    private static final long GONE_MS = 5000;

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
                JSONObject m = new JSONObject(new String(pk.getData(), 0, pk.getLength(), StandardCharsets.UTF_8));
                if (!"nikokadi".equals(m.optString("app")) || id.equals(m.optString("id"))) continue;
                int port = m.optInt("port");
                JSONArray rooms = m.optJSONArray("rooms");
                if (port <= 0 || port > 65535 || rooms == null || rooms.length() > 50) continue;
                Phone p = new Phone();
                p.ip = pk.getAddress().getHostAddress();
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
                byte[] msg = new JSONObject()
                        .put("app", "nikokadi").put("v", 1).put("id", id)
                        .put("port", serverPort).put("rooms", myRooms.get())
                        .toString().getBytes(StandardCharsets.UTF_8);
                for (InetAddress to : targets()) {
                    try {
                        socket.send(new DatagramPacket(msg, msg.length, to, PORT));
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** The broadcast address of every network this phone is on, hotspot included. */
    private static Set<InetAddress> targets() {
        Set<InetAddress> out = new LinkedHashSet<>();
        try {
            out.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.getName().startsWith("rmnet")) continue;
                for (InterfaceAddress a : ni.getInterfaceAddresses()) {
                    if (a.getBroadcast() != null) out.add(a.getBroadcast());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
