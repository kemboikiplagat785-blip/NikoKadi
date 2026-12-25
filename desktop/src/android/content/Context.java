package android.content;

/** Desktop stand-in: PCs need no Wi-Fi multicast lock, so there is no service to hand out. */
public class Context {
    public static final String WIFI_SERVICE = "wifi";

    public Context getApplicationContext() {
        return this;
    }

    public Object getSystemService(String name) {
        return null;
    }
}
