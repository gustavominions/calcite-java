package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.CRC32C;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Single-owner format-2 rotation and retention. The caller exclusively owns the directory. */
final class RescueJournalRotation implements AutoCloseable {
    @FunctionalInterface interface HeaderSource {
        RescueJournalFrames.Header current() throws IOException;
    }

    record Entry(RescueJournalFrames.Record record, long generation, boolean force) {}
    private record Meta(long tick, int length, long checksum, long generation) {}
    private record Named(long number, Path path) {}
    private record Retained(long tick, Map<String, RescueJournalFrames.Record> records) {}

    private static final Pattern COLUMN = Pattern.compile("c\\.-?[0-9]+\\.-?[0-9]+\\.chunk");
    private final Path directory;
    private final String prefix;
    private final long maxBytes;
    private final HeaderSource headers;
    private Map<String, Meta> metadata = new LinkedHashMap<>();
    private RescueJournalFile file;
    private Path path;
    private Object activeFileKey;
    private long size, compactAt;
    private Long oldest;
    private boolean failed, closed, compactionDeferred;

    private RescueJournalRotation(Path directory, String prefix, long maxBytes, HeaderSource headers) {
        this.directory = directory;
        this.prefix = prefix;
        this.maxBytes = maxBytes;
        this.headers = headers;
        this.compactAt = maxBytes;
    }

    /** Starts a fresh file, leaving previous writers' files for the first successful base. */
    static RescueJournalRotation open(Path directory, String prefix, long maxBytes, HeaderSource headers)
            throws IOException {
        if (!prefix.matches("[a-z0-9_.:-]+") || maxBytes <= 0) throw new IllegalArgumentException();
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("not a journal directory");
        var journal = new RescueJournalRotation(directory, prefix, maxBytes, headers);
        journal.rotate(false, false, 0);
        return journal;
    }

    /** Appends one durable batch, then compacts if the size threshold was crossed. */
    synchronized boolean append(long tick, List<Entry> entries) throws IOException {
        requireActive();
        var changes = new LinkedHashMap<String, Meta>();
        var records = new ArrayList<RescueJournalFrames.Record>();
        Long batchOldest = null;
        for (var entry : entries) {
            var record = entry.record;
            if (record.kind() != 1) throw new IllegalArgumentException("expected a file record");
            var payload = record.payload();
            var crc = new CRC32C();
            crc.update(payload, 0, payload.length);
            var meta = new Meta(record.tick(), payload.length, crc.getValue(), entry.generation);
            var previous = changes.getOrDefault(record.key(), metadata.get(record.key()));
            if (previous != null && !entry.force && previous.length == meta.length
                    && previous.checksum == meta.checksum
                    && Long.compareUnsigned(previous.generation, meta.generation) >= 0
                    && !RescueJournalPlan.entityRecord(record.key())) continue;
            records.add(record);
            changes.put(record.key(), meta);
            batchOldest = lower(batchOldest, entry.generation);
        }
        if (records.isEmpty()) return false;
        long nextSize = addSize(size,RescueJournalWriter.frameBytes(records));
        try {
            file.append(tick, records);
        } catch (IOException | RuntimeException failure) {
            failed = true;
            throw failure;
        }
        metadata.putAll(changes);
        if (batchOldest != null) oldest = lower(oldest, batchOldest);
        size = nextSize;
        if (size > compactAt) rotate(true, false, 0, true);
        return true;
    }

    /** Only the active, completely synced journal is eligible for a clean-stop checkpoint. */
    synchronized Map<String,byte[]> checkpointImage(long budget)throws IOException {
        requireActive();
        if(metadata.isEmpty()||size>budget)return Map.of();
        var logs=listed();
        if(logs.size()!=1||!logs.getFirst().path.equals(path)||!Files.isRegularFile(path,NOFOLLOW_LINKS)
                ||Files.size(path)!=size)throw new IOException("journal changed before the full-save barrier");
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            var image=in.readNBytes(Math.toIntExact(size+1));
            if(image.length!=size)throw new IOException("journal length changed before the full-save barrier");
            return Map.of(path.getFileName().toString(),image);
        }
    }

    /** Full save reached disk. Preserve spatial records until their workers have flushed. */
    synchronized void base() throws IOException {
        requireActive();
        rotate(true, true, 0);
    }

    /** Workers flushed records older than this full-save generation. */
    synchronized void prune(long generation) throws IOException {
        requireActive();
        if (oldest != null && Long.compareUnsigned(oldest, generation) < 0)
            rotate(true, true, generation);
    }

    private void rotate(boolean retire, boolean spatialOnly, long generation) throws IOException {
        rotate(retire,spatialOnly,generation,false);
    }

    private void rotate(boolean retire,boolean spatialOnly,long generation,boolean optionalCompaction)throws IOException {
        RescueJournalFile replacement = null;
        try {
            var old = listed();
            var kept = new LinkedHashMap<String, Meta>();
            for (var entry : metadata.entrySet()) {
                if (!spatialOnly || spatial(entry.getKey())
                        && Long.compareUnsigned(entry.getValue().generation, generation) >= 0)
                    kept.put(entry.getKey(), entry.getValue());
            }
            var records = new ArrayList<RescueJournalFrames.Record>();
            long tick = 0;
            if (!kept.isEmpty()) {
                if (path == null || !Files.isRegularFile(path, NOFOLLOW_LINKS))
                    throw new IOException("missing active journal");
                var retained = readRetained(kept);
                tick = retained.tick;
                for (var entry : kept.entrySet()) {
                    var record = retained.records.get(entry.getKey());
                    var meta = entry.getValue();
                    if (record == null || record.kind() != 1 || record.tick() != meta.tick)
                        throw new IOException("missing retained journal record");
                    byte[] payload = record.payload();
                    var crc = new CRC32C();
                    crc.update(payload, 0, payload.length);
                    if (payload.length != meta.length || crc.getValue() != meta.checksum)
                        throw new IOException("retained journal record differs");
                    records.add(record);
                }
            }
            long number = old.isEmpty() ? 1 : old.getLast().number + 1;
            if (number == 0) throw new IOException("journal ordinal exhausted");
            Path next = directory.resolve(prefix + "-" + Long.toUnsignedString(number) + ".bin");
            var header = headers.current();
            long nextSize=RescueJournalWriter.start(header).length;
            var batches=RescueJournalWriter.rewriteBatches(records);
            for(var batch:batches)nextSize=addSize(nextSize,RescueJournalWriter.frameBytes(batch));
            try{
                replacement=optionalCompaction?RescueJournalFile.createForCompaction(next,header):
                        RescueJournalFile.create(next,header);
            }catch(RescueJournalFile.OpenRefused refused){
                // CAL-2891 / D2576: the batch that prompted optional compaction is
                // already durable. No replacement was opened or written; if the old
                // journal is demonstrably still the newest, continue in it. A partial
                // or ambiguous newer file, or a failed required base/prune, still fences.
                if(!canDeferCompaction(old,next))throw refused;
                if(!compactionDeferred)System.getLogger(RescueJournalRotation.class.getName()).log(
                        System.Logger.Level.WARNING,"Could not start compacted rescue journal; keeping the durable active journal: "+refused.getCause());
                compactionDeferred=true;
                compactAt=saturatedAdd(size,maxBytes);
                return;
            }
            for(var batch:batches)replacement.append(tick,batch);
            var identity=Files.readAttributes(next,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!identity.isRegularFile()||identity.size()!=nextSize)throw new IOException("compacted journal changed before publication");
            // The replacement's directory entry must survive a crash before any old file is removed.
            syncDirectory();
            // Publish only after the complete replacement has been synced.
            if (file != null) file.close();
            file = replacement;
            replacement = null;
            path = next;
            activeFileKey=identity.fileKey();
            size = nextSize;
            metadata = kept;
            oldest = null;
            for (var meta : kept.values()) oldest = lower(oldest, meta.generation);
            compactAt = size >= maxBytes ? saturatedAdd(size, maxBytes) : maxBytes;
            if (retire) {
                // As in Journal.sweep, do not remove a newer record after an older
                // journal could not be unlinked: the newer record may suppress a key
                // deliberately dropped by this full-save generation.
                try {
                    for (var item : old) Files.deleteIfExists(item.path);
                } catch (IOException failure) {
                    try { syncDirectory(); }
                    catch (IOException sync) { failure.addSuppressed(sync); }
                    throw failure;
                }
                syncDirectory();
            }
            if(compactionDeferred)System.getLogger(RescueJournalRotation.class.getName()).log(
                    System.Logger.Level.INFO,"Rescue journal compaction resumed");
            compactionDeferred=false;
        } catch (IOException | RuntimeException failure) {
            failed = true;
            if (replacement != null) {
                try { replacement.close(); } catch (IOException close) { failure.addSuppressed(close); }
            }
            throw failure;
        }
    }

    private boolean canDeferCompaction(List<Named> prior,Path next)throws IOException{
        if(path==null||activeFileKey==null||prior.isEmpty()||!prior.getLast().path.equals(path)
                ||!Files.notExists(next,NOFOLLOW_LINKS)||!prior.equals(listed()))return false;
        var found=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        return found.isRegularFile()&&found.size()==size&&activeFileKey.equals(found.fileKey());
    }

    /** Read one frame at a time, limiting compaction to the last synced prefix. */
    private Retained readRetained(Map<String, Meta> kept) throws IOException {
        byte[] magic = "calcite-rescue\n".getBytes(StandardCharsets.US_ASCII);
        var latest = new LinkedHashMap<String, RescueJournalFrames.Record>();
        long tick = 0;
        try (var input = FileChannel.open(path, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
            if (input.size() < size) throw new IOException("short active journal");
            long at = magic.length;
            byte[] headerFrame = readFrame(input, at, size);
            var header = new byte[Math.addExact(magic.length, headerFrame.length)];
            System.arraycopy(magic, 0, header, 0, magic.length);
            System.arraycopy(headerFrame, 0, header, magic.length, headerFrame.length);
            // Check the actual magic as well as the header frame.
            if (!java.util.Arrays.equals(magic, readAt(input, 0, magic.length)))
                throw new IOException("invalid active journal magic");
            var parsedHeader = RescueJournalFrames.read(header);
            if (parsedHeader.header() == null || parsedHeader.problem() != null || parsedHeader.torn() != 0)
                throw new IOException("invalid active journal header");
            at += headerFrame.length;
            while (at < size) {
                byte[] frame = readFrame(input, at, size);
                int total;
                try { total = Math.addExact(header.length, frame.length); }
                catch (ArithmeticException overflow) { throw new IOException("journal frame too large", overflow); }
                var image = java.util.Arrays.copyOf(header, total);
                System.arraycopy(frame, 0, image, header.length, frame.length);
                var parsed = RescueJournalFrames.read(image);
                if (parsed.problem() != null || parsed.torn() != 0 || parsed.batches().size() != 1)
                    throw new IOException("invalid active journal frame");
                var batch = parsed.batches().getFirst();
                if (Long.compareUnsigned(batch.tick(), tick) > 0) tick = batch.tick();
                for (var record : batch.records())
                    if (kept.containsKey(record.key())) latest.put(record.key(), record);
                at += frame.length;
            }
        }
        return new Retained(tick, latest);
    }

    private static byte[] readFrame(FileChannel input, long at, long end) throws IOException {
        if (at > end || end - at < 8) throw new IOException("short journal frame");
        byte[] head = readAt(input, at, 8);
        int body = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (body < 20 || body > Integer.MAX_VALUE - 8 || body > end - at - 8)
            throw new IOException("invalid journal frame length");
        return readAt(input, at, body + 8);
    }

    private static byte[] readAt(FileChannel input, long at, int length) throws IOException {
        var buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            int read = input.read(buffer, at);
            if (read <= 0) throw new IOException("journal read made no progress");
            at += read;
        }
        return buffer.array();
    }

    private void syncDirectory() throws IOException {
        RescueFilesystem.syncDirectory(directory);
    }

    private List<Named> listed() throws IOException {
        var result = new ArrayList<Named>();
        var pattern = Pattern.compile(Pattern.quote(prefix) + "-([0-9]+)\\.bin");
        try (var stream = Files.newDirectoryStream(directory)) {
            for (var item : stream) {
                var match = pattern.matcher(item.getFileName().toString());
                if (!match.matches()) continue;
                try { result.add(new Named(Long.parseUnsignedLong(match.group(1)), item)); }
                catch (NumberFormatException bad) { throw new IOException("invalid journal ordinal", bad); }
            }
        }
        result.sort((a,b) -> Long.compareUnsigned(a.number, b.number));
        for (int i = 1; i < result.size(); i++)
            if (result.get(i - 1).number == result.get(i).number) throw new IOException("duplicate journal ordinal");
        return result;
    }

    private static boolean spatial(String key) {
        int slash = key.lastIndexOf('/');
        if (slash < 0 || !COLUMN.matcher(key.substring(slash + 1)).matches()) return false;
        int parent = key.lastIndexOf('/', slash - 1);
        String dir = key.substring(parent + 1, slash);
        return (parent < 0 || key.startsWith("dimensions/"))
                && (dir.equals("region") || dir.equals("entities") || dir.equals("poi"));
    }

    private static Long lower(Long a, long b) {
        return a == null || Long.compareUnsigned(b, a) < 0 ? b : a;
    }

    private static long addSize(long a, long b) throws IOException {
        try { return Math.addExact(a, b); }
        catch (ArithmeticException overflow) { throw new IOException("journal size exhausted", overflow); }
    }

    private static long saturatedAdd(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    private void requireActive() throws IOException {
        if (failed || closed || file == null) throw new IOException("journal is closed or fenced");
    }

    /** Close while preserving all files for recovery. */
    @Override public synchronized void close() throws IOException {
        closed = true;
        if (file != null) { file.close(); file = null; }
    }
}
