package calcite.world;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class RescueFilesystem {
    private RescueFilesystem() {}

    /** Windows Java does not expose directory fsync. File contents are still forced. */
    static void syncDirectory(Path directory) throws IOException {
        try (var parent = FileChannel.open(directory, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
            parent.force(true);
        } catch (AccessDeniedException denied) {
            if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")
                    || !Files.isDirectory(directory, NOFOLLOW_LINKS)) throw denied;
        }
    }
}
