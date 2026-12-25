package android.content.res;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Desktop stand-in: reads the game's files from the assets folder next to the app. */
public final class AssetManager {
    private final Path root;

    public AssetManager(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public InputStream open(String name) throws IOException {
        Path p = root.resolve(name).normalize();
        if (!p.startsWith(root)) throw new IOException("Outside assets: " + name);
        return Files.newInputStream(p);
    }
}
