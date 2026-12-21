package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class SavedCohortAnvilTest {
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("calcite-cohort-anvil");
        try {
            scopedHandles(root.resolve("readers"));
            System.out.println("SavedCohortAnvilTest: scoped read-only handles and fresh cohort snapshots");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void scopedHandles(Path dir) throws IOException {
        var west = new ChunkPos(-2, 0);
        var east = new ChunkPos(0, 0);
        write(dir, west, ChunkNbtDocument.createFull(west, -4));
        AnvilRegionFile previouslyOpen;
        try (var files = new CohortAnvilReaders(dir)) {
            previouslyOpen = files.forChunk(west);
            require(previouslyOpen == files.forChunk(new ChunkPos(-1,0)), "same negative region read once");
            require(files.forChunk(east) == null, "absent region not created by a read");
            require(ChunkNbtDocument.read(previouslyOpen.read(west).orElseThrow()).position().equals(west), "right slot");
            try {
                previouslyOpen.clear(west, 1);
                throw new AssertionError("cohort could mutate disk");
            } catch (IOException expected) {
                require(expected.getMessage().contains("read-only"), "cohort is read-only");
            }
        }
        try {
            previouslyOpen.read(west);
            throw new AssertionError("cohort leaked its reader");
        } catch (IOException expected) {
            require(expected.getMessage().contains("closed"), "handle closed with cohort");
        }
        write(dir, east, ChunkNbtDocument.createFull(east, -4));
        try (var files = new CohortAnvilReaders(dir)) {
            require(files.forChunk(east).read(east).isPresent(), "a later cohort sees the new region");
        }
    }

    private static void write(Path dir, ChunkPos pos, ChunkNbtDocument doc) throws IOException {
        try (var file = AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)) {
            file.write(pos, doc.bytes(), AnvilCompression.DEFLATE, 100);
        }
    }

    private static void require(boolean pass, String why) {
        if (!pass) throw new AssertionError(why);
    }
}
