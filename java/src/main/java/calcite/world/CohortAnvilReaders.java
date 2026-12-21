package calcite.world;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Read handles confined to one locked, non-generating spawn snapshot. Never shared across admissions. */
final class CohortAnvilReaders implements AutoCloseable {
    private final Path directory;
    // A value of null records an absent region for this snapshot, not for the whole world lease.
    private final Map<ChunkPos, AnvilRegionFile> opened = new LinkedHashMap<>();

    CohortAnvilReaders(Path directory) {
        this.directory = directory;
    }

    AnvilRegionFile forChunk(ChunkPos chunk) throws IOException {
        var region = new ChunkPos(chunk.regionX(), chunk.regionZ());
        var file = opened.get(region);
        if (file == null && !opened.containsKey(region)) {
            try {
                file = AnvilRegionFile.openReadOnly(directory, region.x(), region.z());
            } catch (NoSuchFileException absent) {
                // No creation here. Ticketed loading must reopen after generating a region instead.
            }
            opened.put(region, file);
        }
        return file;
    }

    @Override public void close() throws IOException {
        IOException first = null;
        for (var file : opened.values()) {
            if (file == null) continue;
            try {
                file.close();
            } catch (IOException failure) {
                if (first == null) first = failure;
                else first.addSuppressed(failure);
            }
        }
        opened.clear();
        if (first != null) throw first;
    }
}
