package com.kadi.nikokadi;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URISyntaxException;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Niko Kadi for Windows: runs the same game server and Wi-Fi beacon as the phone app,
 * then shows the game in its own Edge app window. Closing the window ends the program.
 */
public final class DesktopMain {
    public static void main(String[] args) throws Exception {
        Path home = Paths.get(System.getenv().getOrDefault("LOCALAPPDATA", System.getProperty("user.home")), "NikoKadi");
        Files.createDirectories(home);

        // one server per PC: a second start just opens another window on the running one
        RandomAccessFile lockFile = new RandomAccessFile(home.resolve("running.lock").toFile(), "rw");
        FileLock lock = lockFile.getChannel().tryLock();
        Path portFile = home.resolve("port.txt");
        if (lock == null) {
            String port = Files.readString(portFile, StandardCharsets.UTF_8).trim();
            open(home, Integer.parseInt(port));
            return;
        }

        KadiServer server = new KadiServer(new AssetManager(assetsDir()));
        int port = server.start();
        Files.writeString(portFile, Integer.toString(port), StandardCharsets.UTF_8);
        LanBeacon beacon = new LanBeacon(new Context(), port, server::myRooms);
        server.setBeacon(beacon);
        beacon.start();

        if (open(home, port)) waitForWindow(home.resolve("window").resolve("lockfile"));
        else Thread.sleep(Long.MAX_VALUE); // opened in the default browser: keep serving

        beacon.stop();
        server.stop();
        lock.release();
        lockFile.close();
        System.exit(0);
    }

    /** The assets folder beside the app's jar, or the one named by -Dkadi.assets. */
    private static Path assetsDir() throws URISyntaxException {
        String forced = System.getProperty("kadi.assets");
        if (forced != null) return Paths.get(forced);
        Path jar = Paths.get(DesktopMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return jar.getParent().resolve("assets");
    }

    /**
     * Waits until the game window closes. Edge restarts itself in a new process, so instead of
     * waiting on the process we started, watch the lock file Edge keeps open in its profile folder.
     */
    private static void waitForWindow(Path lockfile) throws InterruptedException {
        for (int i = 0; i < 60 && !Files.exists(lockfile); i++) Thread.sleep(500);
        while (true) {
            Thread.sleep(2000);
            try {
                Files.deleteIfExists(lockfile); // fails while Edge holds it
                return;
            } catch (IOException stillOpen) {
                // window still open
            }
        }
    }

    /** Opens the game in an Edge (or Chrome) app window with its own profile; false if neither is installed. */
    private static boolean open(Path home, int port) throws IOException {
        String url = "http://127.0.0.1:" + port + "/";
        List<String> browsers = new ArrayList<>();
        for (String root : new String[]{System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA")}) {
            if (root == null) continue;
            browsers.add(root + "\\Microsoft\\Edge\\Application\\msedge.exe");
            browsers.add(root + "\\Google\\Chrome\\Application\\chrome.exe");
        }
        for (String b : browsers) {
            if (!Files.isRegularFile(Paths.get(b))) continue;
            new ProcessBuilder(b,
                    "--app=" + url,
                    "--user-data-dir=" + home.resolve("window"),
                    "--no-first-run", "--no-default-browser-check",
                    "--disable-features=Translate",
                    "--window-size=1280,800")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return true;
        }
        new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
        return false;
    }
}
