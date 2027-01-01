package calcite.world;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Port of the primary framing and storage operations in storage/region.calx.
 * One instance owns writes to a region. Do not open the same writable region twice.
 * Content is an opaque, uncompressed NBT byte sequence; this class does no data fixing.
 */
public final class AnvilRegionFile implements AutoCloseable {
    public static final int SECTOR_BYTES = 4096;
    public static final int HEADER_BYTES = 8192;
    private static final int STAGING_BYTES = 2 * 1024 * 1024;
    private static final int SLOTS = 1024, EXTERNAL_FLAG = 128, MAX_SECTOR = 0xffffff;
    private final int rx, rz;
    private final boolean durable, writable;
    private final Path regionDirectory;
    private final Consumer<FixtureDiagnostic> fixtureDiagnostics;
    record FixtureDiagnostic(int severity, String message) {}
    private final FileChannel file;
    private final int[] locations = new int[SLOTS], timestamps = new int[SLOTS];
    private Allocation allocation = new Allocation(new BitSet(), 0);
    private BitSet externalSlots;
    private final List<String> diagnostics = new ArrayList<>();
    private boolean closed, failedWrite, newNamePending;
    // Padding may still be due after an explicit sync (e.g. clear on a short last sector).
    private boolean checkPaddingOnClose, needsCloseForce;
    private Object createdFileKey;
    private ByteBuffer headerBuffer, batchBuffer;

    private enum Mode { OPEN_OR_CREATE, READ_ONLY, CREATE_NEW, EXISTING }

    public static AnvilRegionFile open(Path regionDirectory, int rx, int rz, boolean durable) throws IOException {
        return new AnvilRegionFile(regionDirectory, rx, rz, durable, Mode.OPEN_OR_CREATE, null);
    }

    /** An existing region, without creation, writes or header repair side effects. */
    public static AnvilRegionFile openReadOnly(Path regionDirectory, int rx, int rz) throws IOException {
        return new AnvilRegionFile(regionDirectory, rx, rz, false, Mode.READ_ONLY, null);
    }

    /** Existing durable region under an exclusive physical world owner. */
    static AnvilRegionFile openExistingDurable(Path directory,int rx,int rz)throws IOException{
        return new AnvilRegionFile(directory,rx,rz,true,Mode.EXISTING,null);
    }
    /** Never open a file that appeared after replay preflight, or recreate one that disappeared. */
    static AnvilRegionFile openForReplay(Path directory, int rx, int rz, boolean missing) throws IOException {
        return new AnvilRegionFile(directory, rx, rz, true, missing ? Mode.CREATE_NEW : Mode.EXISTING, null);
    }

    /** Existing inline journal-owned batch only: one actual held descriptor
     * defers body/header forces until the owner's explicit final fence.
     * Never create a name, open an external batch or defer an unjournaled save. */
    static AnvilRegionFile openExistingInlineDeferred(Path directory,int rx,int rz)throws IOException {
        return new AnvilRegionFile(directory,rx,rz,false,Mode.EXISTING,null);
    }

    /** Native RegionFile.is_late: only a successful explicit sync clears it. */
    synchronized boolean late()throws IOException {
        ensureOpen();return needsCloseForce;
    }

    // Only RegionOracle uses the original repair/diagnostic semantics, inside its disposable
    // fixture directory. Public open/read/save still reject unsafe on-disk allocation.
    static AnvilRegionFile openFixture(Path directory, Consumer<FixtureDiagnostic> diagnostics) throws IOException {
        return new AnvilRegionFile(directory, 0, 0, false, Mode.OPEN_OR_CREATE, Objects.requireNonNull(diagnostics));
    }

    private AnvilRegionFile(Path directory, int rx, int rz, boolean durable, Mode mode,
                            Consumer<FixtureDiagnostic> fixtureDiagnostics) throws IOException {
        this.rx = rx; this.rz = rz; this.durable = durable; this.writable = mode != Mode.READ_ONLY;
        this.fixtureDiagnostics = fixtureDiagnostics;
        this.regionDirectory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        if (mode == Mode.OPEN_OR_CREATE) {
            if(durable)RescueFilesystem.createDirectories(regionDirectory);
            else Files.createDirectories(regionDirectory);
        }
        Path path = regionDirectory.resolve(filename());
        file=switch(mode){
            case READ_ONLY -> FileChannel.open(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
            case EXISTING -> openExisting(path);
            case CREATE_NEW -> createNew(path);
            case OPEN_OR_CREATE -> durable?openDurable(path):FileChannel.open(path,
                    StandardOpenOption.CREATE,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        };
        boolean ok = false;
        try {
            if(newNamePending){
                var found=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(!found.isRegularFile())throw new IOException("created Anvil path is not a regular file: "+path);
                createdFileKey=found.fileKey();
            }
            loadHeader();
            ok = true;
        } finally {
            if (!ok) file.close();
        }
    }

    private static FileChannel openExisting(Path path)throws IOException {
        return FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
    }
    private FileChannel createNew(Path path)throws IOException {
        var channel=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.READ,
                StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        newNamePending=durable;
        return channel;
    }
    // Existing regions take the original single-open hot path; CREATE_NEW gives
    // the exact publication ownership only when the name really did not exist.
    private FileChannel openDurable(Path path)throws IOException {
        try{return openExisting(path);}
        catch(NoSuchFileException missing){
            try{return createNew(path);}
            catch(FileAlreadyExistsException raced){return openExisting(path);}
        }
    }

    private void syncCreatedName()throws IOException {
        if(!newNamePending)return;
        var found=Files.readAttributes(regionDirectory.resolve(filename()),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!found.isRegularFile()||(createdFileKey!=null&&!createdFileKey.equals(found.fileKey())))
            throw new IOException("created Anvil file changed before durable publication: "+filename());
        RescueFilesystem.syncDirectory(regionDirectory);
        newNamePending=false;createdFileKey=null;
    }
    private void loadHeader() throws IOException {
        allocation.used.set(0, 2);
        long size = file.size();
        if (size == 0) return;
        if (size < HEADER_BYTES) {
            if (fixtureDiagnostics == null) diagnostics.add("truncated Anvil header (" + size + " bytes)");
            else note(1, "Region file " + filename() + " has truncated header: " + size);
        }
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES);
        if (writable) headerBuffer = header;
        long n = Math.min(size, HEADER_BYTES);
        if (n > 0) {
            header.limit((int) n);
            readFully(file, header, 0);
        }
        header.clear(); // unread bytes were zero-filled, matching the header buffer convention.
        for (int i = 0; i < SLOTS; i++) locations[i] = header.getInt();
        for (int i = 0; i < SLOTS; i++) timestamps[i] = header.getInt();
        long sectors = (size + SECTOR_BYTES - 1) / SECTOR_BYTES;
        for (int i = 0; i < SLOTS; i++) {
            int location = locations[i];
            if (location == 0) continue;
            int start = location >>> 8, count = location & 255;
            if (fixtureDiagnostics != null) {
                String key = "Region file " + filename();
                String message = null;
                if (start < 2) message = " has invalid sector at index: " + i + "; sector " + start + " overlaps with header";
                else if (count == 0) message = " has an invalid sector at index: " + i + "; size has to be > 0";
                else if ((long)start * SECTOR_BYTES > size)
                    message = " has an invalid sector at index: " + i + "; sector " + start + " is out of bounds";
                if (message == null) allocation.used.set(start, start + count);
                else {
                    locations[i] = 0;
                    note(1, key + message);
                }
                continue;
            }
            int usedAt = allocation.used.nextSetBit(start);
            if (start < 2 || count == 0 || start + count > sectors ||
                    (usedAt >= 0 && usedAt < start + count)) {
                diagnostics.add("unsafe sector allocation at slot " + i + ": " + start + "+" + count);
                locations[i] = 0;
            } else allocation.used.set(start, start + count);
        }
    }
    public synchronized List<String> diagnostics() { return List.copyOf(diagnostics); }

    public synchronized boolean hasChunk(ChunkPos pos) throws IOException {
        ensureOpen(); return locations[checkedSlot(pos)] != 0;
    }

    /** Native RegionStorage.presence: sixteen x+z*32 header words for this
     * same open, admitted file. No cached absence across an open or write,
     * and no sanitized damaged header may become a generation absence proof. */
    synchronized long[] presenceWords()throws IOException{
        ensureOpen();
        if(writable||fixtureDiagnostics!=null||!diagnostics.isEmpty())throw new IOException("unsafe region presence header");
        var words=new long[SLOTS>>>6];
        for(int i=0;i<SLOTS;i++)if(locations[i]!=0)words[i>>>6]|=1L<<(i&63);
        return words;
    }
    /** Raw 32-bit seconds-since-epoch header field. Use Integer.toUnsignedLong for post-2038 dates. */
    public synchronized int timestamp(ChunkPos pos) throws IOException {
        ensureOpen(); return timestamps[checkedSlot(pos)];
    }
    public synchronized Optional<byte[]> read(ChunkPos pos) throws IOException {
        ensureOpen();
        int location = locations[checkedSlot(pos)];
        if (location == 0) return Optional.empty();
        long start = (long) (location >>> 8) * SECTOR_BYTES;
        ByteBuffer prefix = ByteBuffer.allocate(5);
        readFully(file, prefix, start);
        prefix.flip();
        int n = prefix.getInt(), flags = prefix.get() & 255;
        if (n < 1) throw new IOException("invalid Anvil chunk length at " + pos);
        AnvilCompression compression = AnvilCompression.fromId(flags & ~EXTERNAL_FLAG);
        byte[] body;
        if ((flags & EXTERNAL_FLAG) != 0) {
            if (n != 1) throw new IOException("nonempty external chunk pointer at " + pos);
            Path path = regionDirectory.resolve(pos.externalFilename());
            try (InputStream read = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                body = AnvilCompression.readBounded(read, AnvilCompression.MAX_COMPRESSED_BYTES);
            }
        } else {
            int count = location & 255;
            if (n > count * SECTOR_BYTES - 4) throw new IOException("Anvil payload exceeds its reserved sectors at " + pos);
            ByteBuffer buffer = ByteBuffer.allocate(n - 1);
            readFully(file, buffer, start + 5);
            body = buffer.array();
        }
        return Optional.of(compression.decompress(body));
    }
    /** Exact inline Anvil framing, for the detached stock recovery preflight and readback. */
    synchronized Optional<byte[]> readInlineRecord(ChunkPos pos) throws IOException {
        ensureOpen();
        int location = locations[checkedSlot(pos)];
        if (location == 0) return Optional.empty();
        long start = (long) (location >>> 8) * SECTOR_BYTES;
        var prefix = ByteBuffer.allocate(5);
        readFully(file, prefix, start);
        int bytes = prefix.getInt(0), codec = Byte.toUnsignedInt(prefix.get(4));
        if ((codec & EXTERNAL_FLAG) != 0) throw new IOException("external Anvil record outside stock replay at " + pos);
        if (bytes < 1 || bytes > (location & 255) * SECTOR_BYTES - 4)
            throw new IOException("invalid inline Anvil record length at " + pos);
        AnvilCompression.fromId(codec);
        var record = ByteBuffer.allocate(bytes + 4);
        record.put(prefix.array());
        readFully(file, record, start + 5);
        return Optional.of(record.array());
    }

    /** Detached first-level read scope only. Reuse the parsed allocation
     * while the same physical file is held, but never follow a stale selected
     * slot header when an outside writer has preserved size/mtime. */
    synchronized boolean currentReadSlot(ChunkPos pos)throws IOException {
        ensureOpen();
        if(writable)throw new IOException("read-slot witness requires a read-only region");
        int slot=checkedSlot(pos);
        if(file.size()==0)return locations[slot]==0&&timestamps[slot]==0;
        var word=ByteBuffer.allocate(4);
        readFully(file,word,slot*4L);
        if(word.getInt(0)!=locations[slot])return false;
        word.clear();
        readFully(file,word,(SLOTS+slot)*4L);
        return word.getInt(0)==timestamps[slot];
    }

    synchronized boolean isExternal(ChunkPos pos)throws IOException {
        ensureOpen();
        int location=locations[checkedSlot(pos)];
        if(location==0)return false;
        var flag=ByteBuffer.allocate(1);
        readFully(file,flag,(long)(location>>>8)*SECTOR_BYTES+4);
        return (flag.get(0)&EXTERNAL_FLAG)!=0;
    }

    /** Journal framing contains the compressed stream, including for external Anvil slots. */
    synchronized Optional<byte[]> readJournalRecord(ChunkPos pos) throws IOException {
        ensureOpen();
        int location = locations[checkedSlot(pos)];
        if (location == 0) return Optional.empty();
        long start = (long) (location >>> 8) * SECTOR_BYTES;
        var prefix = ByteBuffer.allocate(5);
        readFully(file, prefix, start);
        int length = prefix.getInt(0), flags = Byte.toUnsignedInt(prefix.get(4));
        if ((flags & EXTERNAL_FLAG) == 0) return readInlineRecord(pos);
        if (length != 1) throw new IOException("invalid external Anvil pointer at " + pos);
        AnvilCompression.fromId(flags & ~EXTERNAL_FLAG);
        byte[] packed;
        try (var in = Files.newInputStream(regionDirectory.resolve(pos.externalFilename()),
                StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            packed = AnvilCompression.readBounded(in, AnvilCompression.MAX_COMPRESSED_BYTES);
        }
        return Optional.of(ByteBuffer.allocate(Math.addExact(packed.length, 5))
                .putInt(packed.length + 1).put((byte)(flags & ~EXTERNAL_FLAG)).put(packed).array());
    }

    synchronized Optional<byte[]> readFixture(ChunkPos pos) throws IOException {
        ensureOpen();
        if (fixtureDiagnostics == null) throw new IllegalStateException("not an isolated compatibility fixture");
        int location = locations[checkedSlot(pos)];
        if (location == 0) return Optional.empty();
        long start = (long) (location >>> 8) * SECTOR_BYTES;
        int capacity = (location & 255) * SECTOR_BYTES;
        int length = (int)Math.max(0, Math.min(capacity, file.size() - start));
        if (length < 5) {
            note(2, "Chunk " + shown(pos) + " header is truncated: expected " + capacity + " but read " + length);
            return Optional.empty();
        }
        var record = ByteBuffer.allocate(length);
        readFully(file,record,start);
        record.flip();
        int declared = record.getInt(), rawId = record.get() & 255;
        if (declared == 0) {
            note(1, "Chunk " + shown(pos) + " is allocated, but stream is missing");
            return Optional.empty();
        }
        int stream = declared - 1;
        byte[] compressed;
        if ((rawId & EXTERNAL_FLAG) != 0) {
            if (stream != 0) note(1, "Chunk has both internal and external streams");
            Path path = regionDirectory.resolve(pos.externalFilename());
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                note(2, "External chunk path " + pos.externalFilename() + " is not file");
                return Optional.empty();
            }
            try (InputStream in = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                compressed = AnvilCompression.readBounded(in, AnvilCompression.MAX_COMPRESSED_BYTES);
            }
        } else {
            if (stream > record.remaining()) {
                note(2, "Chunk " + shown(pos) + " stream is truncated: expected " + stream + " but read " + record.remaining());
                return Optional.empty();
            }
            if (stream < 0) {
                note(2, "Declared size " + declared + " of chunk " + shown(pos) + " is negative");
                return Optional.empty();
            }
            compressed = new byte[stream];
            record.get(compressed);
        }
        int id = rawId & ~EXTERNAL_FLAG;
        if (id == 127) {
            try (var in = new DataInputStream(new ByteArrayInputStream(compressed))) {
                String text = in.readUTF();
                int colon = text.indexOf(':');
                String namespace = colon <= 0 ? "minecraft" : text.substring(0, colon);
                String name = colon < 0 ? text : text.substring(colon + 1);
                String message = !namespace.equals("..") && namespace.matches("[a-z0-9_.-]*") && name.matches("[a-z0-9/._-]*")
                        ? "Unrecognized custom compression " + namespace + ":" + name : "Invalid custom compression id " + text;
                note(2, message);
            }
            return Optional.empty();
        }
        if (id < 1 || id > 4) {
            note(2, "Chunk " + shown(pos) + " has invalid chunk stream version " + id);
            return Optional.empty();
        }
        return Optional.of(AnvilCompression.fromId(id).decompress(compressed));
    }

    synchronized void writeFixture(ChunkPos pos, byte[] data) throws IOException {
        if (fixtureDiagnostics == null) throw new IllegalStateException("not an isolated compatibility fixture");
        if (data.length == 0 || data.length > AnvilCompression.MAX_COMPRESSED_BYTES)
            throw new IOException("fixture chunk requires a compression byte and bounded length");
        writeRaw(pos, checkedSlot(pos), Arrays.copyOfRange(data,1,data.length), data[0] & 255,1);
    }

    private String filename() { return "r." + rx + "." + rz + ".mca"; }
    private static String shown(ChunkPos pos) { return "[" + pos.x() + ", " + pos.z() + "]"; }
    private void note(int severity, String message) { fixtureDiagnostics.accept(new FixtureDiagnostic(severity, message)); }

    public void write(ChunkPos pos, byte[] nbt, AnvilCompression compression) throws IOException {
        write(pos, nbt, compression, (int) Instant.now().getEpochSecond());
    }
    public void write(ChunkPos pos, byte[] nbt, AnvilCompression compression, int timestamp) throws IOException {
        int slot = checkedSlot(pos);
        if (nbt.length == 0) throw new IOException("refusing empty Anvil save at " + pos);
        // Compress outside the region lock so independently queued writes can encode in parallel.
        byte[] packed = Objects.requireNonNull(compression, "compression").compress(nbt);
        writeEncoded(pos, slot, packed, compression, timestamp);
    }
    synchronized void checkReplacePreflight(ChunkPos pos) throws IOException {
        ensureWritable();
        checkedSlot(pos);
    }

    synchronized void checkEncodedReplacePreflight(ChunkPos pos, int bytes, AnvilCompression compression)
            throws IOException {
        ensureWritable();
        if (sectorsFor(bytes) >= 256) checkExternalCodec(pos, locations[checkedSlot(pos)], compression.id());
    }

    synchronized void writePreflightCompressed(ChunkPos pos, byte[] packed, AnvilCompression compression, int timestamp)
            throws IOException {
        rejectEmptySave(pos, packed, compression);
        writeEncoded(pos, checkedSlot(pos), packed, compression, timestamp);
    }

    private static void rejectEmptySave(ChunkPos pos, byte[] packed, AnvilCompression codec) throws IOException {
        if (codec.emptySave(packed)) throw new IOException("refusing empty Anvil save at " + pos);
    }

    record EncodedChunk(ChunkPos position, byte[] packed) {}
    private record Placement(EncodedChunk chunk, int slot, int start, int sectors, int old, boolean external) {}

    /** Apply a preflighted batch with one region header, retaining every old slot until then. */
    synchronized void writePreflightBatch(List<EncodedChunk> chunks, AnvilCompression compression, int timestamp)
            throws IOException {
        ensureWritable();
        if (chunks.isEmpty()) return;
        var allocated = allocation.copy();
        var slots = new BitSet(SLOTS);
        var writes = new ArrayList<Placement>(chunks.size());
        for (var chunk : chunks) {
            int slot = checkedSlot(chunk.position());
            rejectEmptySave(chunk.position(), chunk.packed(), compression);
            if (slots.get(slot)) throw new IllegalArgumentException("duplicate chunk in region write batch");
            slots.set(slot);
            int needed = sectorsFor(chunk.packed().length);
            boolean external = needed >= 256;
            int old = locations[slot];
            if (external) checkExternalCodec(chunk.position(), old, compression.id());
            int sectors = external ? 1 : needed;
            writes.add(new Placement(chunk, slot, allocated.take(sectors), sectors, old, external));
        }
        try (var sidecars = new Sidecars()) {
            scanSidecars();
            long oldEnd = file.size();
            for (var write : writes) if (write.external())
                stageExternal(write.chunk().position(), write.chunk().packed(), sidecars);
            // A failed body write may still have written part of the region.
            startingWrite();
            writeBatchBodies(writes, compression.id(), oldEnd);
            pad();
            if (durable) file.force(true);
            for (var write : writes) {
                locations[write.slot()] = (write.start() << 8) | write.sectors();
                timestamps[write.slot()] = timestamp;
            }
            sidecars.publishHeaderAndStreams();
            boolean removedExternal=false;
            for (var write : writes) {
                if (write.external()) externalSlots.set(write.slot());
                else removedExternal|=removeSidecar(write.chunk().position(),write.slot());
            }
            // The header is already forced. Persist the obsolete names' removal
            // together, once per region batch, instead of leaving orphan .mcc files
            // after a crash or syncing each inline overwrite.
            syncRemovedNames(removedExternal);
            syncCreatedName();
            allocation = allocated;
            for (var write : writes) release(write.old());
        } catch (IOException failure) {
            failedWrite = true;
            throw failure;
        }
    }

    private synchronized void writeEncoded(ChunkPos pos, int slot, byte[] packed, AnvilCompression compression,
                                           int timestamp) throws IOException {
        writeRaw(pos, slot, packed, compression.id(), timestamp);
    }

    private void writeRaw(ChunkPos pos, int slot, byte[] packed, int compressionId, int timestamp) throws IOException {
        ensureWritable();
        int needed = sectorsFor(packed.length);
        boolean external = needed >= 256;
        int old = locations[slot];
        if (external) checkExternalCodec(pos, old, compressionId);
        int n = external ? 1 : needed;
        int start = allocation.take(n);
        scanSidecars();
        try (var sidecars = new Sidecars()) {
            if (external) stageExternal(pos, packed, sidecars);
            startingWrite();
            writeRecord(packed, compressionId, start, external);
            pad();
            if (durable) file.force(true);
            // Old sectors stay allocated through publication of the new header.
            locations[slot] = (start << 8) | n;
            timestamps[slot] = timestamp;
            sidecars.publishHeaderAndStreams();
            if (external) externalSlots.set(slot);
            else syncRemovedNames(removeSidecar(pos,slot));
            syncCreatedName();
            release(old);
        } catch (IOException failure) {
            // An I/O failure may leave an uncertain partial commit. Reopen before mutating again.
            failedWrite = true;
            throw failure;
        }
    }

    private void stageExternal(ChunkPos pos, byte[] packed, Sidecars sidecars) throws IOException {
        if (fixtureDiagnostics != null) note(1, "Saving oversized chunk " + shown(pos) + " (" + (packed.length + 5)
                + " bytes) to external file " + pos.externalFilename());
        sidecars.stage(regionDirectory.resolve(pos.externalFilename()), packed);
    }

    private void writeBatchBodies(List<Placement> writes, int codec, long oldEnd) throws IOException {
        // Sort writes, not allocations: the caller's chunk order still determines every header entry.
        var ordered = new ArrayList<>(writes);
        ordered.sort(Comparator.comparingInt(Placement::start));
        for (int i = 0; i < ordered.size();) {
            var first = ordered.get(i);
            long start = (long) first.start() * SECTOR_BYTES;
            int sectors = first.sectors();
            int end = i + 1;
            if (start >= oldEnd) {
                while (end < ordered.size()) {
                    var next = ordered.get(end);
                    if (first.start() + sectors != next.start()
                            || sectors + next.sectors() > STAGING_BYTES / SECTOR_BYTES) break;
                    sectors += next.sectors();
                    end++;
                }
            }
            if (end == i + 1) {
                // Reused sector tails are part of the original file, not padding we can overwrite.
                writeRecord(first.chunk().packed(), codec, first.start(), first.external());
            } else {
                int bytes = sectors * SECTOR_BYTES;
                if (batchBuffer == null || batchBuffer.capacity() < bytes) batchBuffer = ByteBuffer.allocate(bytes);
                batchBuffer.clear();
                for (int j = i; j < end; j++) {
                    var write = ordered.get(j);
                    int padded = batchBuffer.position() + write.sectors() * SECTOR_BYTES;
                    putRecord(batchBuffer, write.chunk().packed(), codec, write.external());
                    Arrays.fill(batchBuffer.array(), batchBuffer.position(), padded, (byte) 0);
                    batchBuffer.position(padded);
                }
                writeFully(file, batchBuffer.flip(), start);
            }
            i = end;
        }
    }

    private void writeRecord(byte[] packed, int codec, int start, boolean external) throws IOException {
        var record = ByteBuffer.allocate(external ? 5 : packed.length + 5);
        putRecord(record, packed, codec, external);
        writeFully(file, record.flip(), (long) start * SECTOR_BYTES);
    }

    private static void putRecord(ByteBuffer record, byte[] packed, int codec, boolean external) {
        record.putInt(external ? 1 : packed.length + 1);
        record.put((byte) (codec | (external ? EXTERNAL_FLAG : 0)));
        if (!external) record.put(packed);
    }
    private static int sectorsFor(int bytes) {
        return (bytes + 5 + SECTOR_BYTES - 1) / SECTOR_BYTES;
    }

    private void checkExternalCodec(ChunkPos pos, int location, int codec) throws IOException {
        if (location == 0 || fixtureDiagnostics != null) return;
        var flag = ByteBuffer.allocate(1);
        readFully(file, flag, (long) (location >>> 8) * SECTOR_BYTES + 4);
        int previous = flag.get(0) & 255;
        // The old header points to the same sidecar until the new stub is published.
        if ((previous & EXTERNAL_FLAG) != 0 && (previous & ~EXTERNAL_FLAG) != codec)
            throw new IOException("cannot change compression of an external Anvil chunk at " + pos);
    }

    public synchronized void clear(ChunkPos pos, int timestamp) throws IOException {
        clear(pos,timestamp,true);
    }

    /** The ordinary entity save has already verified an inline slot and does not remove a sidecar. */
    synchronized void clearInlinePreflight(ChunkPos pos,byte[] expected,int timestamp)throws IOException {
        if(!Files.notExists(regionDirectory.resolve(pos.externalFilename()),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("inline clear refuses an external or orphan chunk file at "+pos);
        if(!Arrays.equals(expected,readInlineRecord(pos).orElse(null)))
            throw new IOException("inline clear source changed at "+pos);
        clear(pos,timestamp,false);
    }

    /** Remove a verified referenced external stream; never treat an orphan as an entity slot. */
    synchronized void clearExternalPreflight(ChunkPos pos,byte[] expected,int timestamp)throws IOException {
        ensureWritable();
        if(!isExternal(pos)||!Files.isRegularFile(regionDirectory.resolve(pos.externalFilename()),LinkOption.NOFOLLOW_LINKS)
                ||!Arrays.equals(expected,readJournalRecord(pos).orElse(null)))
            throw new IOException("external clear source changed at "+pos);
        scanSidecars();
        externalSlots.set(checkedSlot(pos));
        clear(pos,timestamp,true);
    }

    private void clear(ChunkPos pos,int timestamp,boolean removeExternal)throws IOException {
        ensureWritable();
        int slot = checkedSlot(pos);
        int old = locations[slot];
        if (old == 0) return;
        if (removeExternal) scanSidecars();
        try {
            locations[slot] = 0;
            timestamps[slot] = timestamp;
            startingWrite();
            writeHeader();
            if (removeExternal)syncRemovedNames(removeSidecar(pos,slot));
            release(old);
        } catch (IOException failure) {
            failedWrite = true;
            throw failure;
        }
    }
    /** The replay owner holds this exact raw journal record; null is an already cleared slot. */
    record MatchedChunk(ChunkPos position,byte[] record) {}
    @FunctionalInterface interface MatchedSidecar { void rewrite(Path path,byte[] content)throws IOException; }

    /** CAL-2953: re-issue the matched physical writes, without allocating, changing timestamps,
     * reconstructing the header, or clearing an already absent slot. A previous failed writeback
     * may have left these exact bytes visible in the cache only. */
    synchronized void rewriteMatched(List<MatchedChunk> matches,MatchedSidecar sidecars)throws IOException {
        ensureWritable();
        if(!durable)throw new IOException("matched recovery requires a durable region");
        if(matches.isEmpty())return;
        var slots=new BitSet(SLOTS);
        for(var match:matches){
            int slot=checkedSlot(match.position());
            if(slots.get(slot))throw new IOException("duplicate matched Anvil slot at "+match.position());
            slots.set(slot);
            if(!Arrays.equals(match.record(),readJournalRecord(match.position()).orElse(null)))
                throw new IOException("matched Anvil record changed at "+match.position());
        }
        long size=file.size();
        if(size==0){file.force(true);return;}
        var header=ByteBuffer.allocate(HEADER_BYTES);
        readFully(file,header,0);
        for(int i=0;i<SLOTS;i++){
            if(header.getInt(i*4)!=locations[i]||header.getInt((SLOTS+i)*4)!=timestamps[i])
                throw new IOException("matched Anvil header changed before rewrite");
        }
        // The last sector need not be fully padded. Copy only the physical bytes that exist.
        var part=ByteBuffer.allocate(255*SECTOR_BYTES);
        boolean wrote=false;
        try{
            for(var match:matches){
                var pos=match.position();int entry=locations[checkedSlot(pos)];
                if(entry==0)continue;
                long from=(long)(entry>>>8)*SECTOR_BYTES;
                int count=(int)Math.min((long)(entry&255)*SECTOR_BYTES,size-from);
                if(count<5)throw new IOException("matched Anvil sector missing at "+pos);
                part.clear().limit(count);
                readFully(file,part,from);
                byte[] record=match.record();
                if((part.get(4)&EXTERNAL_FLAG)!=0){
                    // The bytes the owner compared include the exact external compressed stream.
                    if(record==null||part.getInt(0)!=1||
                            (Byte.toUnsignedInt(part.get(4))&~EXTERNAL_FLAG)!=Byte.toUnsignedInt(record[4]))
                        throw new IOException("matched external pointer changed at "+pos);
                    sidecars.rewrite(regionDirectory.resolve(pos.externalFilename()),Arrays.copyOfRange(record,5,record.length));
                }else if(record==null||record.length>count||
                        !Arrays.equals(part.array(),0,record.length,record,0,record.length)){
                    throw new IOException("matched inline sector changed at "+pos);
                }
                part.flip();
                writeFully(file,part,from);
                wrote=true;
            }
            if(wrote)file.force(true);
            if(file.size()!=size)throw new IOException("matched Anvil extent changed during rewrite");
            var after=ByteBuffer.allocate(HEADER_BYTES);
            readFully(file,after,0);
            if(!Arrays.equals(header.array(),after.array()))throw new IOException("matched Anvil header changed during rewrite");
            header.flip();
            writeFully(file,header,0);
            file.force(true);
            after.clear();
            readFully(file,after,0);
            if(!Arrays.equals(header.array(),after.array()))throw new IOException("matched Anvil header did not read back");
            for(var match:matches)
                if(!Arrays.equals(match.record(),readJournalRecord(match.position()).orElse(null)))
                    throw new IOException("matched Anvil record did not read back at "+match.position());
        }catch(IOException failure){
            failedWrite=true;
            throw failure;
        }
    }

    private void startingWrite() {
        // Mark before I/O. Even a short or failed write may need fencing on abandonment.
        checkPaddingOnClose = true;
        needsCloseForce = true;
    }

    public synchronized void force() throws IOException {
        ensureOpen();
        file.force(true);
        syncCreatedName();
        // Like RegionFile.sync: only an explicit, successful fence discharges close.
        // The per-write body/header barriers must not clear this obligation.
        needsCloseForce = false;
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        try (FileChannel closingFile = file) {
            IOException failure=null;
            // A clear publishes the header without going through normal payload padding.
            // CAL-2864: failure to pad must not prevent fencing earlier writes.
            if(!failedWrite)try{
                if((checkPaddingOnClose||fixtureDiagnostics!=null)&&file.size()%SECTOR_BYTES!=0){
                    needsCloseForce=true;
                    pad();
                }
            }catch(IOException e){failure=e;}
            // A failed non-durable write abandons the in-memory header, not the writes
            // made before it. There may be no further open of this region to sync them.
            // Never rewrite/repair a failed header on close.
            if((!failedWrite&&(needsCloseForce||newNamePending))||(failedWrite&&!durable&&needsCloseForce))try{
                closingFile.force(true);
                if(!failedWrite)syncCreatedName();
            }catch(IOException e){
                if(failure==null)failure=e;else failure.addSuppressed(e);
            }
            if(failure!=null)throw failure;
        }
    }
    private int checkedSlot(ChunkPos pos) {
        Objects.requireNonNull(pos, "position");
        if (pos.regionX() != rx || pos.regionZ() != rz) throw new IllegalArgumentException("chunk is outside this region");
        return pos.regionIndex();
    }
    private void ensureOpen() throws IOException {
        if (closed) throw new IOException("Anvil region is closed");
        if (failedWrite) throw new IOException("Anvil region needs reopening after failed write");
    }
    private void ensureWritable() throws IOException {
        ensureOpen();
        if (!writable) throw new IOException("Anvil region was opened read-only");
        if (!diagnostics.isEmpty()) throw new IOException("refusing to change damaged Anvil header; repair separately");
    }
    private static final class Allocation {
        final BitSet used;
        int firstFreeWord;
        Allocation(BitSet used, int firstFreeWord) { this.used = used; this.firstFreeWord = firstFreeWord; }
        Allocation copy() { return new Allocation((BitSet) used.clone(), firstFreeWord); }
        int take(int n) throws IOException {
            int start = used.nextClearBit(firstFreeWord << 6);
            // A small hole is still available for a later smaller allocation.
            firstFreeWord = start >>> 6;
            while (start <= MAX_SECTOR && start + n <= MAX_SECTOR + 1) {
                int next = used.nextSetBit(start);
                if (next < 0 || next - start >= n) {
                    used.set(start, start + n);
                    return start;
                }
                start = used.nextClearBit(next);
            }
            throw new IOException("Anvil region ran out of addressable sectors");
        }
    }

    private void release(int location) {
        if (location != 0) {
            int start = location >>> 8;
            allocation.used.clear(start, start + (location & 255));
            allocation.firstFreeWord = Math.min(allocation.firstFreeWord, start >>> 6);
        }
    }

    private void scanSidecars() {
        if (externalSlots != null) return;
        externalSlots = new BitSet(SLOTS);
        // The fixture writer may create sidecars between operations on the same open region.
        if (fixtureDiagnostics != null) return;
        try (var paths = Files.newDirectoryStream(regionDirectory, "c.*.mcc")) {
            for (var path : paths) {
                String name = path.getFileName().toString();
                int sep = name.indexOf('.', 2), end = name.length() - 4;
                if (sep < 0 || sep >= end) continue;
                try {
                    int x = Integer.parseInt(name, 2, sep, 10), z = Integer.parseInt(name, sep+1, end, 10);
                    var pos = new ChunkPos(x,z);
                    if (pos.regionX() == rx && pos.regionZ() == rz) externalSlots.set(pos.regionIndex());
                } catch (NumberFormatException ignored) {}
            }
        } catch (IOException | DirectoryIteratorException unavailable) {
            externalSlots.set(0, SLOTS);
        }
    }

    private boolean removeSidecar(ChunkPos pos,int slot)throws IOException {
        boolean known=externalSlots.get(slot);
        if(fixtureDiagnostics==null&&!known)return false;
        boolean removed=Files.deleteIfExists(regionDirectory.resolve(pos.externalFilename()));
        externalSlots.clear(slot);
        return known||removed;
    }

    private void syncRemovedNames(boolean removed)throws IOException{
        if(durable&&removed&&!newNamePending)RescueFilesystem.syncDirectory(regionDirectory);
        // For a new region, syncCreatedName() already fences this same directory.
    }

    private void writeHeader() throws IOException {
        if (headerBuffer == null) headerBuffer = ByteBuffer.allocate(HEADER_BYTES);
        ByteBuffer data = headerBuffer.clear();
        for (int v : locations) data.putInt(v);
        for (int v : timestamps) data.putInt(v);
        data.flip();
        writeFully(file, data, 0);
        if (durable) file.force(true);
    }
    private void pad() throws IOException {
        long size = file.size();
        if (size % SECTOR_BYTES != 0) {
            long padded = (size + SECTOR_BYTES - 1) / SECTOR_BYTES * SECTOR_BYTES;
            writeFully(file, ByteBuffer.wrap(new byte[]{0}), padded - 1);
        }
    }
    // An existing external slot still reads its old .mcc until the new header is on disk.
    private final class Sidecars implements AutoCloseable {
        private record Move(Path temp, Path destination) {}
        private List<Move> staged;
        private boolean headerStarted;

        void stage(Path destination, byte[] bytes) throws IOException {
            if (staged == null) staged = new ArrayList<>();
            Path temp = Files.createTempFile(regionDirectory, "calcite-anvil-", ".tmp");
            staged.add(new Move(temp, destination));
            try (var out = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                writeFully(out, ByteBuffer.wrap(bytes), 0);
                // CAL-2864: forcing the MCA later never forces this independent file.
                out.force(true);
            }
        }

        void publishHeaderAndStreams() throws IOException {
            // Once the first header byte can change, a staged stream may be the only copy.
            headerStarted = true;
            writeHeader();
            if (staged == null) return;
            for (var move : staged) {
                try {
                    Files.move(move.temp(), move.destination(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(move.temp(), move.destination(), StandardCopyOption.REPLACE_EXISTING);
                }
                // Sync the renamed sidecar's directory entry even with ordinary
                // region sync disabled. A later MCA force cannot persist this name.
                RescueFilesystem.syncDirectory(regionDirectory);
            }
            staged.clear();
        }

        @Override public void close() throws IOException {
            if (staged == null || headerStarted) return;
            IOException failed = null;
            for (var move : staged) {
                try { Files.deleteIfExists(move.temp()); }
                catch (IOException e) {
                    if (failed == null) failed = e; else failed.addSuppressed(e);
                }
            }
            if (failed != null) throw failed;
        }
    }
    private static void readFully(FileChannel ch, ByteBuffer target, long at) throws IOException {
        while (target.hasRemaining()) {
            int n = ch.read(target, at);
            if (n <= 0) throw new EOFException("truncated Anvil record");
            at += n;
        }
    }
    private static void writeFully(FileChannel ch, ByteBuffer target, long at) throws IOException {
        while (target.hasRemaining()) {
            int n = ch.write(target, at);
            if (n <= 0) throw new IOException("could not write Anvil record");
            at += n;
        }
    }
}
