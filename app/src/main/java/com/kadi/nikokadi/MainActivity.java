package com.kadi.nikokadi;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

/** Runs the game server on this phone and shows the game in a WebView. */
public class MainActivity extends Activity {
    private static final int SUN = 0xFFF6DC95, PAPER = 0xFFFBF6EA, INK = 0xFF0B1422;

    private KadiServer server;
    private LanBeacon beacon;
    private WebView web;
    private TextView bar;
    private int port;
    private String joinUrl;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            showAddress();
            ui.postDelayed(this, 5000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(0xFF08162A);

        bar = new TextView(this);
        bar.setTextColor(PAPER);
        bar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bar.setGravity(Gravity.CENTER);
        int pad = dp(8);
        bar.setPadding(pad * 2, pad, pad * 2, pad);
        bar.setOnClickListener(v -> share());
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        web.setBackgroundColor(0xFF0F2A4A);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMediaPlaybackRequiresUserGesture(false); // card sounds
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("127.0.0.1".equals(u.getHost())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u)); // outside links open in the browser
                return true;
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        try {
            server = new KadiServer(getAssets());
            port = server.start();
            beacon = new LanBeacon(this, port, server::myRooms);
            server.setBeacon(beacon);
            beacon.start();
        } catch (Exception e) {
            bar.setText("Couldn't start the game server: " + e.getMessage());
            return;
        }
        web.loadUrl("http://127.0.0.1:" + port + "/");

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> moveTaskToBack(true));
        }
    }

    // Back keeps the game running in the background instead of ending it for everyone.
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        moveTaskToBack(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresh);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(refresh);
        if (web != null) web.destroy();
        if (beacon != null) beacon.stop();
        if (server != null) server.stop();
        super.onDestroy();
    }

    private void showAddress() {
        if (server == null) return;
        String ip = wifiAddress();
        if (ip == null) {
            joinUrl = null;
            bar.setTypeface(null, Typeface.NORMAL);
            bar.setText("Playing the computer or online works anywhere. For Wi-Fi rooms, join Wi-Fi or turn on your hotspot.");
            return;
        }
        joinUrl = "http://" + ip + ":" + port;
        bar.setTypeface(null, Typeface.BOLD);
        bar.setText(android.text.Html.fromHtml(
                "No app? Friends on this Wi-Fi can open <font color='#F6DC95'>" + joinUrl + "</font> · tap to share",
                android.text.Html.FROM_HTML_MODE_LEGACY));
    }

    private void share() {
        if (joinUrl == null) {
            Toast.makeText(this, "Join Wi-Fi or turn on your hotspot first.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Let's play Niko Kadi! On the same Wi-Fi, open " + joinUrl);
        startActivity(Intent.createChooser(send, "Invite friends"));
    }

    /** The phone's address on Wi-Fi or its own hotspot, or null. */
    private static String wifiAddress() {
        String fallback = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName();
                boolean wifi = name.startsWith("wlan") || name.startsWith("swlan")
                        || name.startsWith("ap") || name.startsWith("softap");
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    if (wifi) return a.getHostAddress();
                    if (fallback == null && !name.startsWith("rmnet")) fallback = a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
