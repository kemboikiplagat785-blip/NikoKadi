package com.kadi.nikokadi;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.os.VibrationEffect;
import android.speech.tts.TextToSpeech;
import java.util.Locale;
import android.os.Vibrator;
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
    private static final int SUN = 0xFFE9D9B0, PAPER = 0xFFF6F1E4, INK = 0xFF15120D;

    private KadiServer server;
    private LanBeacon beacon;
    /** Keeps Wi-Fi out of power saving while the game is open, so moves are not held back (as BSAT does). */
    private WifiManager.WifiLock wifiLock;
    private WebView web;
    private TextView bar;
    private int port;
    private String joinUrl;
    private TextToSpeech tts;
    private boolean ttsReady;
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
        root.setBackgroundColor(0xFF0B130F);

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
        web.setBackgroundColor(0xFF131C17);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMediaPlaybackRequiresUserGesture(false); // card sounds
        web.addJavascriptInterface(new Object() {
            /** A short buzz when it's your turn. */
            @JavascriptInterface
            public void vibrate(int ms) {
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v == null || !v.hasVibrator()) return;
                v.vibrate(VibrationEffect.createOneShot(Math.max(10, Math.min(ms, 600)), VibrationEffect.DEFAULT_AMPLITUDE));
            }

            /** A strong double buzz when you have to pick up a penalty. */
            @JavascriptInterface
            public void thud(int cards) {
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v == null || !v.hasVibrator()) return;
                int n = Math.max(1, Math.min(cards, 5));
                long[] t = new long[n * 2];
                int[] a = new int[n * 2];
                for (int i = 0; i < n; i++) {
                    t[i * 2] = i == 0 ? 0 : 70;
                    t[i * 2 + 1] = 90;
                    a[i * 2 + 1] = 255;
                }
                v.vibrate(VibrationEffect.createWaveform(t, a, -1));
            }

            /** Says a short reaction out loud, in Swahili when the phone has that voice. */
            @JavascriptInterface
            public void speak(String text) {
                if (tts == null || !ttsReady || text == null) return;
                String say = text.length() > 40 ? text.substring(0, 40) : text;
                tts.speak(say, TextToSpeech.QUEUE_FLUSH, null, "kadi");
            }
        }, "KadiNative");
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
        fitOrientation();

        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) return;
            int r = tts.setLanguage(new Locale("sw", "KE"));
            if (r < 0) r = tts.setLanguage(new Locale("en", "KE"));
            if (r < 0) tts.setLanguage(Locale.ENGLISH);
            tts.setSpeechRate(1.05f);
            ttsReady = true;
        });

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
        fitOrientation();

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
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        fitOrientation();
    }

    /** Landscape is full screen: no address bar and no system bars (swipe from an edge to see them). */
    @SuppressWarnings("deprecation")
    private void fitOrientation() {
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        bar.setVisibility(land && server != null ? View.GONE : View.VISIBLE);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController w = getWindow().getInsetsController();
            if (w == null) return;
            if (land) {
                w.hide(WindowInsets.Type.systemBars());
                w.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                w.show(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(land
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    : 0);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresh);
        try {
            if (wifiLock == null) {
                WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wifi != null) {
                    wifiLock = wifi.createWifiLock(Build.VERSION.SDK_INT >= 29
                            ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                            : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nikokadi");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null) wifiLock.acquire();
        } catch (RuntimeException ignored) {
            // no Wi-Fi lock: the game still works, a little slower on some phones
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresh);
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(refresh);
        if (tts != null) tts.shutdown();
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
                "No app? Friends on this Wi-Fi can open <font color='#E9D9B0'>" + joinUrl + "</font> · tap to share",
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
