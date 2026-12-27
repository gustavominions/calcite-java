package calcite.world;

import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Observe actual force(true) calls, not simulated close/dirty decisions. */
public final class AnvilExplicitSyncTest {
    private static final ChunkPos A = new ChunkPos(0,0), B = new ChunkPos(1,0);
    private static final byte[] FIRST = {7,3,1}, SECOND = {2,4,8};
    private static final AnvilCompression RAW = AnvilCompression.STORED;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("calcite-explicit-region-sync");
        try {
            // A native-compatible unpadded file: the record and header are complete.
            Path shortDir = root.resolve("short");
            try (var file = AnvilRegionFile.open(shortDir,0,0,false)) { file.write(A,FIRST,RAW,11); }
            try (var file = FileChannel.open(path(shortDir),StandardOpenOption.WRITE)) {
                file.truncate(AnvilRegionFile.HEADER_BYTES + 5 + FIRST.length);
            }
            Map<Path,Integer> want = new LinkedHashMap<>();
            Path capture = root.resolve("calls.jfr");
            try (var recording = new Recording()) {
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();
                recording.start();
                for (boolean durable : List.of(false,true)) {
                    Path dir = root.resolve("explicit-"+durable);
                    try (var file = AnvilRegionFile.open(dir,0,0,durable)) {
                        file.write(A,FIRST,RAW,11);
                        file.force(); file.force(); // explicit calls always fence, including a clean handle
                        file.clear(B,22); // absent: no write, does not rearm close
                    }
                    want.put(path(dir),durable ? 4 : 2);
                    check(dir,false);
                    dir = root.resolve("automatic-"+durable);
                    try (var file = AnvilRegionFile.open(dir,0,0,durable)) {
                        file.write(A,FIRST,RAW,11);
                    }
                    want.put(path(dir),durable ? 3 : 1); // automatic barriers never discharge close
                    check(dir,false);
                    dir = root.resolve("batch-"+durable);
                    try (var file = AnvilRegionFile.open(dir,0,0,durable)) {
                        file.write(A,FIRST,RAW,11); file.force();
                        file.writePreflightBatch(List.of(new AnvilRegionFile.EncodedChunk(B,SECOND)),RAW,22);
                    }
                    want.put(path(dir),durable ? 6 : 2); // later write rearms close, including a batch
                    check(dir,true);
                }
                try (var file = AnvilRegionFile.open(shortDir,0,0,false)) {
                    file.clear(A,31); file.force(); // clear writes the header, not sector padding
                }
                want.put(path(shortDir),2); // pad after explicit sync changed the extent and must be fenced
                if (Files.size(path(shortDir)) != 3L * AnvilRegionFile.SECTOR_BYTES)
                    throw new AssertionError("close skipped padding");
                try (var file = AnvilRegionFile.openReadOnly(shortDir,0,0)) {
                    if (file.hasChunk(A) || file.timestamp(A)!=31) throw new AssertionError("clear was lost");
                }
                recording.stop();
                recording.dump(capture);
            }
            Map<Path,Integer> got = new HashMap<>();
            for (var event : RecordingFile.readAllEvents(capture)) {
                if (!event.getEventType().getName().equals("jdk.FileForce")) continue;
                Path file = Path.of(event.getString("path")).toAbsolutePath().normalize();
                if (want.containsKey(file)) {
                    if (!event.getBoolean("metaData")) throw new AssertionError("data-only sync: "+file);
                    got.merge(file,1,Integer::sum);
                }
            }
            if (!got.equals(want)) throw new AssertionError("expected "+want+", observed "+got);
            System.out.println("AnvilExplicitSyncTest: seven physical MCA force counts, metadata and cold content exact");
        } finally {
            try (var paths=Files.walk(root)) {
                for (var p:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static Path path(Path dir) { return dir.resolve("r.0.0.mca").toAbsolutePath().normalize(); }

    private static void check(Path dir,boolean b) throws Exception {
        try (var f=AnvilRegionFile.openReadOnly(dir,0,0)) {
            if (f.hasChunk(B)!=b || !Arrays.equals(f.read(A).orElse(null),FIRST)
                    || f.timestamp(A)!=11 || b && (!Arrays.equals(f.read(B).orElse(null),SECOND) || f.timestamp(B)!=22))
                throw new AssertionError("cold content mismatch in "+dir);
        }
    }
}
