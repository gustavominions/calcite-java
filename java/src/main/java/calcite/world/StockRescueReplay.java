package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Explicit offline replay on a private copy with inline records, into existing or new regions.
 * No startup caller, archival, rollback, or crash-atomic guarantee. Keep the original and journals.
 */
final class StockRescueReplay implements AutoCloseable {
    private final Path world;
    private final FileChannel channel;
    private final FileLock lease;
    private boolean uncertain;

    record Applied(int files, int records) {}
    record Preview(long batches, long tick, long tornBytes, int files, int records, int newRegions) {}
    private record FileTarget(Path path, byte[] bytes, boolean changed) {}
    private record RegionTarget(Path folder, int x, int z) {
        Path path() { return folder.resolve("r." + x + "." + z + ".mca"); }
    }
    private record ChunkTarget(ChunkPos position, byte[] before, byte[] record, AnvilCompression codec) {
        boolean changed() { return !Arrays.equals(before, record); }
    }
    private record RegionPlan(boolean missing, List<ChunkTarget> chunks) {
        boolean needsWrite() { return missing || chunks.stream().anyMatch(ChunkTarget::changed); }
    }
    private record Prepared(RescueJournalPlan.Plan plan, List<FileTarget> files, Map<RegionTarget,RegionPlan> regions) {}
    @FunctionalInterface interface AfterWrite { void applied(String key) throws IOException; }

    private StockRescueReplay(Path world, FileChannel channel, FileLock lease) {
        this.world = world; this.channel = channel; this.lease = lease;
    }

    static StockRescueReplay lockPrivateCopy(Path path) throws IOException {
        var world = path.toAbsolutePath().normalize();
        requireDirectories(world.getRoot(), world);
        var lock = world.resolve("session.lock");
        requireRegular(lock);
        requireUnshared(lock);
        var channel = FileChannel.open(lock, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
        try {
            var lease = channel.tryLock();
            if (lease == null) throw new IOException("world session.lock is already held");
            return new StockRescueReplay(world, channel, lease);
        } catch (IOException | RuntimeException failure) {
            try { channel.close(); } catch (IOException close) { failure.addSuppressed(close); }
            if (failure instanceof OverlappingFileLockException)
                throw new IOException("world session.lock is already held", failure);
            throw failure;
        }
    }

    synchronized Applied apply(String level, Map<String, byte[]> journals, int timestamp) throws IOException {
        return apply(level, journals, timestamp, key -> {});
    }

    synchronized Applied apply(String level, Map<String, byte[]> journals, int timestamp, AfterWrite witness)
            throws IOException {
        if (!lease.isValid()) throw new IOException("offline replay requires a held session.lock");
        if (uncertain) throw new IOException("replay interrupted: close and inspect the copy before applying again");
        var ready = prepare(world, level, journals, true);
        var files = ready.files;
        var regions = ready.regions;

        int fileWrites = 0, recordWrites = 0;
        // The original's ordinary path writes files first, then region folders.
        // A partial exception leaves the private copy uncertain; the journal is untouched.
        uncertain = true;
        for (var row : files) {
            if (row.changed) {
                replayDirectories(world, row.path.getParent(), true);
                if (attributesIfPresent(row.path) != null) requireRegular(row.path);
                replace(row.path, row.bytes);
                fileWrites++;
                witness.applied(world.relativize(row.path).toString());
            }
        }
        for (var entry : regions.entrySet()) {
            var key = entry.getKey();
            var planned = entry.getValue();
            if (!planned.needsWrite()) continue;
            if (planned.missing) {
                replayDirectories(world, key.folder, true);
            } else {
                requireDirectories(world, key.folder);
                requireRegular(key.path());
                requireUnshared(key.path());
            }
            for (var edit : planned.chunks) requireNoSidecar(key, edit.position);
            try (var region = AnvilRegionFile.openForReplay(key.folder, key.x, key.z, planned.missing)) {
                if (!region.diagnostics().isEmpty()) throw new IOException("damaged Anvil header: " + key.path());
                for (var edit : planned.chunks) {
                    if (!Arrays.equals(edit.before, region.readInlineRecord(edit.position).orElse(null)))
                        throw new IOException("stock rescue slot changed after preflight at " + edit.position);
                }
                boolean wroteChunk = false;
                for (var edit : planned.chunks) {
                    if (!edit.changed()) continue;
                    requireNoSidecar(key, edit.position);
                    if (edit.record == null) region.clear(edit.position, timestamp);
                    else region.writePreflightCompressed(edit.position,
                            Arrays.copyOfRange(edit.record, 5, edit.record.length), edit.codec, timestamp);
                    recordWrites++;
                    wroteChunk = true;
                    witness.applied(world.relativize(key.path()).toString());
                }
                // Calx opens a missing region even for an entity clear. An absent slot leaves a zero-byte file.
                if (planned.missing && !wroteChunk) {
                    region.force();
                    witness.applied(world.relativize(key.path()).toString());
                }
            }
        }

        for (var row : files) {
            requireDirectories(world, row.path.getParent());
            if (!Arrays.equals(row.bytes, read(row.path)))
                throw new IOException("stock rescue file did not read back: " + row.path);
        }
        for (var entry : regions.entrySet()) {
            var key = entry.getKey();
            requireDirectories(world, key.folder);
            try (var region = AnvilRegionFile.openReadOnly(key.folder, key.x, key.z)) {
                if (!region.diagnostics().isEmpty()) throw new IOException("damaged Anvil header after replay: " + key.path());
                if (entry.getValue().missing && entry.getValue().chunks.stream().noneMatch(ChunkTarget::changed)
                        && Files.size(key.path()) != 0)
                    throw new IOException("stock rescue empty region did not read back: " + key.path());
                for (var edit : entry.getValue().chunks) {
                    if (!Arrays.equals(edit.record, region.readInlineRecord(edit.position).orElse(null)))
                        throw new IOException("stock rescue record did not read back at " + edit.position);
                }
            }
        }
        uncertain = false;
        return new Applied(fileWrites, recordWrites);
    }

    /** The caller holds the source's shared lock. Neither this check nor prepare writes anything. */
    static Preview preview(Path world, String level, Map<String,byte[]> journals) throws IOException {
        var ready = prepare(world, level, journals, false);
        int files = 0, records = 0, newRegions = 0;
        for (var file : ready.files) if (file.changed) files++;
        for (var region : ready.regions.values()) {
            if (region.missing) newRegions++;
            for (var chunk : region.chunks) if (chunk.changed()) records++;
        }
        var plan = ready.plan;
        return new Preview(plan.batches(), plan.tick(), plan.tornBytes(), files, records, newRegions);
    }

    private static Prepared prepare(Path world, String level, Map<String,byte[]> journals, boolean privateCopy)
            throws IOException {
        requireDirectory(world);
        var plan = RescueJournalPlan.plan(level, read(world.resolve("level.dat")), journals);
        var files = new ArrayList<FileTarget>();
        for (var row : plan.files()) {
            Path path = resolveTarget(world, row.key());
            byte[] bytes = row.payload();
            var prior = replayDirectories(world, path.getParent(), false) ? readIfPresent(path) : null;
            files.add(new FileTarget(path, bytes, !Arrays.equals(bytes, prior)));
        }
        var regions = new LinkedHashMap<RegionTarget, RegionPlan>();
        for (var batch : plan.regions()) {
            Path folder = resolveTarget(world, batch.folder());
            boolean folderExists = replayDirectories(world, folder, false);
            // Open each affected region read-only before any writes, including after later folders.
            var entries = new LinkedHashMap<RegionTarget, List<RescueJournalPlan.RegionEdit>>();
            for (var edit : batch.edits()) {
                var p = edit.position();
                entries.computeIfAbsent(new RegionTarget(folder, p.regionX(), p.regionZ()), k -> new ArrayList<>()).add(edit);
            }
            for (var entry : entries.entrySet()) {
                var key = entry.getKey();
                boolean missing = !folderExists || attributesIfPresent(key.path()) == null;
                if (!missing) {
                    requireRegular(key.path());
                    if (privateCopy) requireUnshared(key.path());
                }
                var chunks = new ArrayList<ChunkTarget>();
                try (var region = missing ? null : AnvilRegionFile.openReadOnly(folder, key.x, key.z)) {
                    if (region != null && !region.diagnostics().isEmpty())
                        throw new IOException("damaged Anvil header: " + key.path());
                    for (var edit : entry.getValue()) {
                        if (folderExists) requireNoSidecar(key, edit.position());
                        var before = region == null ? null : region.readInlineRecord(edit.position()).orElse(null);
                        var record = edit.delete() ? null : edit.payload();
                        var codec = record == null ? null : AnvilCompression.fromId(Byte.toUnsignedInt(record[4]));
                        chunks.add(new ChunkTarget(edit.position(), before, record, codec));
                    }
                }
                regions.put(key, new RegionPlan(missing, chunks));
            }
        }
        return new Prepared(plan, files, regions);
    }

    private static void requireNoSidecar(RegionTarget key, ChunkPos position) throws IOException {
        if (attributesIfPresent(key.folder.resolve(position.externalFilename())) != null)
            throw new IOException("external Anvil path outside stock replay at " + position);
    }

    private static Path resolveTarget(Path world, String key) throws IOException {
        Path file = world.resolve(key).normalize();
        if (!file.startsWith(world) || file.equals(world)) throw new IOException("invalid stock rescue target");
        return file;
    }

    // The original creates stock save and Anvil folders before publication. Preview stops at
    // the first missing component; replay creates segments only after whole-plan validation.
    private static boolean replayDirectories(Path root, Path parent, boolean create) throws IOException {
        requireDirectory(root);
        var current = root;
        for (var component : root.relativize(parent)) {
            if (component.toString().isEmpty()) continue;
            current = current.resolve(component);
            var attrs = attributesIfPresent(current);
            if (attrs == null) {
                if (!create) return false;
                Files.createDirectory(current);
            } else if (!attrs.isDirectory()) {
                throw new IOException("stock rescue expects a real directory: " + current);
            }
        }
        return true;
    }

    private static void requireDirectories(Path base, Path end) throws IOException {
        requireDirectory(base);
        for (var part : base.relativize(end)) {
            if (part.toString().isEmpty()) continue;
            base = base.resolve(part);
            requireDirectory(base);
        }
    }

    private static BasicFileAttributes attributesIfPresent(Path path) throws IOException {
        try { return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS); }
        catch (NoSuchFileException absent) { return null; }
    }

    private static void requireDirectory(Path dir) throws IOException {
        if (!Files.readAttributes(dir, BasicFileAttributes.class, NOFOLLOW_LINKS).isDirectory())
            throw new IOException("stock rescue expects a real directory: " + dir);
    }

    private static void requireRegular(Path path) throws IOException {
        if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile())
            throw new IOException("stock rescue expects an existing regular file: " + path);
    }

    private static void requireUnshared(Path path) throws IOException {
        try {
            if (!Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS)))
                throw new IOException("stock rescue refuses shared files: " + path);
        } catch (UnsupportedOperationException unsupported) {
            throw new IOException("stock rescue requires Unix link counts for privately owned regions", unsupported);
        }
    }

    private static byte[] read(Path path) throws IOException {
        requireRegular(path);
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            return AnvilCompression.readBounded(in, AnvilCompression.MAX_COMPRESSED_BYTES);
        }
    }

    private static byte[] readIfPresent(Path path) throws IOException {
        return attributesIfPresent(path) == null ? null : read(path);
    }

    private static void replace(Path path, byte[] bytes) throws IOException {
        Path tmp = Files.createTempFile(path.getParent(), "calcite-replay-", ".dat");
        try {
            try (var output = FileChannel.open(tmp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) {
                var data = ByteBuffer.wrap(bytes);
                while (data.hasRemaining()) output.write(data);
                output.force(true);
            }
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Override public synchronized void close() throws IOException {
        channel.close();
    }
}
