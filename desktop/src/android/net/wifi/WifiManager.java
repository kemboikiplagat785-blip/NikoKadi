package android.net.wifi;

/** Desktop stand-in. Context.getSystemService returns null, so this is never created. */
public final class WifiManager {
    private WifiManager() {
    }

    public MulticastLock createMulticastLock(String tag) {
        return new MulticastLock();
    }

    public static final class MulticastLock {
        private boolean held;

        public void setReferenceCounted(boolean b) {
        }

        public void acquire() {
            held = true;
        }

        public void release() {
            held = false;
        }

        public boolean isHeld() {
            return held;
        }
    }
}
