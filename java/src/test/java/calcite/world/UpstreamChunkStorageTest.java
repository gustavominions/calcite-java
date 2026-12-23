package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class UpstreamChunkStorageTest {
    public static void main(String[] args) throws Exception {
        stagedExternalBatch();
        for (boolean batch : List.of(false,true)) failedExternalPublish(batch);
        contiguousAppends();
        firstFitAndSidecars();
        partialRetrogen();
        System.out.println("UpstreamChunkStorageTest: exact append batches, staged sidecars and partial retrogen");
    }

    private static void stagedExternalBatch() throws Exception {
        var dir = Files.createTempDirectory("anvil-staged-");
        var a = new ChunkPos(0,0);
        var b = new ChunkPos(1,0);
        byte[] old = new byte[256 * 4096], next = old.clone();
        next[0] = 37;
        try {
            try (var region = AnvilRegionFile.open(dir,0,0,true)) {
                region.write(a,old,AnvilCompression.STORED,11);
            }
            var writes = List.of(new AnvilRegionFile.EncodedChunk(a,next),new AnvilRegionFile.EncodedChunk(b,next));
            // Abort while staging the second slot, before the new region header can be published.
            var failure = new UncheckedIOException(new IOException("interrupted batch"));
            var calls = new int[1];
            try (var region = AnvilRegionFile.openFixture(dir, diagnostic -> {
                if (++calls[0] == 2) throw failure;
            })) {
                try {
                    region.writePreflightBatch(writes,AnvilCompression.STORED,12);
                    throw new AssertionError("injected callback was not reached");
                } catch (UncheckedIOException e) { if (e != failure) throw e; }
            }
            try (var region = AnvilRegionFile.open(dir,0,0,true)) {
                assert region.timestamp(a) == 11 && !region.hasChunk(b);
                assert Arrays.equals(region.read(a).orElseThrow(),old);
                try (var paths = Files.list(dir)) { assert paths.noneMatch(p -> p.toString().endsWith(".tmp")); }
                region.writePreflightBatch(writes,AnvilCompression.STORED,13);
            }
            try (var region = AnvilRegionFile.openReadOnly(dir,0,0)) {
                for (var pos : List.of(a,b)) {
                    assert region.timestamp(pos) == 13;
                    assert Arrays.equals(region.read(pos).orElseThrow(),next);
                }
            }
        } finally {
            try (var paths = Files.walk(dir)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void failedExternalPublish(boolean batch) throws Exception {
        var dir = Files.createTempDirectory("anvil-publish-");
        var a = new ChunkPos(0,0);
        var b = new ChunkPos(1,0);
        byte[] first = filled(256*4096,0x36), second = filled(256*4096,0x72);
        var blocked = batch ? b : a;
        try {
            // The header succeeds, then the external stream cannot replace a nonempty directory.
            var bad = Files.createDirectory(dir.resolve(blocked.externalFilename()));
            Files.write(bad.resolve("keep"),new byte[]{1});
            try (var region = AnvilRegionFile.open(dir,0,0,true)) {
                try {
                    if (batch) region.writePreflightBatch(List.of(new AnvilRegionFile.EncodedChunk(a,first),
                            new AnvilRegionFile.EncodedChunk(b,second)),AnvilCompression.STORED,14);
                    else region.write(a,second,AnvilCompression.STORED,14);
                    throw new AssertionError("published a stream over a directory");
                } catch (IOException expected) {
                    try { region.write(new ChunkPos(2,0),new byte[]{1},AnvilCompression.STORED,15);
                        throw new AssertionError("wrote through a fenced region"); }
                    catch (IOException fenced) { assert fenced.getMessage().contains("reopening"); }
                }
            }
            try (var region = AnvilRegionFile.openReadOnly(dir,0,0)) {
                assert region.isExternal(blocked) && region.timestamp(blocked)==14;
                if (batch) assert Arrays.equals(region.read(a).orElseThrow(),first);
            }
            var kept = new ArrayList<java.nio.file.Path>();
            try (var paths = Files.newDirectoryStream(dir,"calcite-anvil-*.tmp")) { paths.forEach(kept::add); }
            assert kept.size()==1 : "only the stream not yet published must remain";
            assert Arrays.equals(Files.readAllBytes(kept.getFirst()),second);
            Files.delete(bad.resolve("keep"));
            Files.delete(bad);
            Files.move(kept.getFirst(),bad);
            try (var region = AnvilRegionFile.openReadOnly(dir,0,0)) {
                assert Arrays.equals(region.read(blocked).orElseThrow(),second);
            }
        } finally {
            try (var paths = Files.walk(dir)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void contiguousAppends() throws Exception {
        var root = Files.createTempDirectory("anvil-append-");
        var single = root.resolve("single");
        var batch = root.resolve("batch");
        var file = "r.0.0.mca";
        var codec = AnvilCompression.STORED;
        try (var reference = AnvilRegionFile.open(single,0,0,true);
             var candidate = AnvilRegionFile.open(batch,0,0,true)) {
            var hole = new ChunkPos(0,0);
            for (var region : List.of(reference,candidate)) {
                region.write(hole, filled(4091,0x7e),codec,1);
                region.write(new ChunkPos(1,0),new byte[]{1},codec,1);
                region.clear(hole,2);
            }
            var external = new ChunkPos(6,0);
            // The 2-sector record has to append before the small record can reuse sector 2.
            // A second run crosses the staging cap; a third reuses the dirty staging buffer.
            var batches = List.of(List.of(
                    new AnvilRegionFile.EncodedChunk(new ChunkPos(4,0),filled(5001,0x33)),
                    new AnvilRegionFile.EncodedChunk(new ChunkPos(5,0),new byte[]{2,3}),
                    new AnvilRegionFile.EncodedChunk(external,filled(256*4096,0x44)),
                    new AnvilRegionFile.EncodedChunk(new ChunkPos(7,0),filled(4000,0x55))),
                    List.of(new AnvilRegionFile.EncodedChunk(new ChunkPos(8,0),filled(800_000,0x66)),
                            new AnvilRegionFile.EncodedChunk(new ChunkPos(9,0),filled(800_000,0x77)),
                            new AnvilRegionFile.EncodedChunk(new ChunkPos(10,0),filled(800_000,0x22))),
                    List.of(new AnvilRegionFile.EncodedChunk(new ChunkPos(11,0),new byte[]{11}),
                            new AnvilRegionFile.EncodedChunk(new ChunkPos(12,0),new byte[]{12})));
            int timestamp = 3;
            for (var writes : batches) {
                for (var record : writes) reference.write(record.position(),record.packed(),codec,timestamp);
                candidate.writePreflightBatch(writes,codec,timestamp++);
                assert Files.mismatch(single.resolve(file),batch.resolve(file)) == -1 : "region bytes changed";
                assert Files.mismatch(single.resolve(external.externalFilename()),batch.resolve(external.externalFilename())) == -1;
            }
            var bytes = Files.readAllBytes(batch.resolve(file));
            assert bytes[2*4096+7] == 0x7e && bytes[3*4096-1] == 0x7e : "reused sector tail zeroed";
            try (var reopened = AnvilRegionFile.openReadOnly(batch,0,0)) {
                for (var writes : batches) for (var record : writes)
                    assert Arrays.equals(reopened.read(record.position()).orElseThrow(), record.packed());
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void firstFitAndSidecars() throws Exception {
        var root = Files.createTempDirectory("anvil-fit-");
        int[] expected = new int[1024];
        var busy = new java.util.BitSet();
        busy.set(0,2);
        var codec = AnvilCompression.STORED;
        var random = new java.util.Random(3046);
        var stale = new ChunkPos(-32,-32);
        var otherRegion = new ChunkPos(0,0);
        try (var region = AnvilRegionFile.open(root,-1,-1,false)) {
            // Lazy scan must find an existing orphan, without deleting another region's same slot.
            Files.write(root.resolve(stale.externalFilename()),new byte[]{0});
            Files.write(root.resolve(otherRegion.externalFilename()),new byte[]{9});
            Files.write(root.resolve("c.-32.invalid.mcc"),new byte[]{8});
            for (int round=0; round<12; round++) {
                var writes = new ArrayList<AnvilRegionFile.EncodedChunk>();
                var slots = new java.util.LinkedHashSet<Integer>();
                if (round == 0) slots.add(0);
                while (slots.size()<70) slots.add(random.nextInt(160));
                var before = expected.clone();
                for (int slot : slots) {
                    var pos = new ChunkPos(-32+(slot&31),-32+(slot>>5));
                    int sectors = 1+random.nextInt(5);
                    int first = 2;
                    // Deliberately start at the header every time, without a scan hint.
                    while (true) {
                        int collision = busy.nextSetBit(first);
                        if (collision<0 || collision>=first+sectors) break;
                        first = collision+1;
                    }
                    busy.set(first,first+sectors);
                    expected[slot] = (first<<8)|sectors;
                    writes.add(new AnvilRegionFile.EncodedChunk(pos,new byte[sectors*4096-5]));
                }
                region.writePreflightBatch(writes,codec,round+1);
                for (int slot : slots) if (before[slot]!=0) {
                    int old = before[slot]>>>8;
                    busy.clear(old,old+(before[slot]&255));
                }
                try (var in = new java.io.DataInputStream(Files.newInputStream(root.resolve("r.-1.-1.mca")))) {
                    for (int location : expected) assert in.readInt()==location : "allocator changed first-fit placement";
                }
            }
            assert Files.notExists(root.resolve(stale.externalFilename()));
            assert Files.readAllBytes(root.resolve(otherRegion.externalFilename()))[0]==9;
            assert Files.readAllBytes(root.resolve("c.-32.invalid.mcc"))[0]==8;
            // A sidecar created after the scan is tracked by this handle until clear.
            region.write(stale,filled(256*4096,42),codec,30);
            assert Files.size(root.resolve(stale.externalFilename()))==256*4096;
            region.clear(stale,31);
            assert Files.notExists(root.resolve(stale.externalFilename()));
        } finally {
            try (var paths = Files.walk(root)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static byte[] filled(int size, int value) {
        var bytes = new byte[size];
        Arrays.fill(bytes,(byte)value);
        return bytes;
    }

    private static void partialRetrogen() {
        var log = new ArrayList<String>();
        var target = new StringTag("full");
        var invalid = new StringTag("bad status");
        var run = ChunkSidecarNbt.mixedList(List.of(new StringTag("empty"),new IntTag(1),target));
        var normalized = normalize(new CompoundTag(Map.of("target_status",target,"statuses_to_rerun",run,
                "has_below_zero_retrogen",invalid)),log);
        assert log.size() == 1 && log.getFirst().endsWith(": Not a number; Not a string; target_status cannot be empty") : log;
        assert ChunkSidecarNbt.elements(normalized.children().get("statuses_to_rerun")).equals(List.of(new StringTag("minecraft:full")));
        assert !normalized.children().containsKey("has_below_zero_retrogen");
        log.clear();
        normalized = normalize(new CompoundTag(Map.of("target_status",target,"statuses_to_rerun",new IntArrayTag(new int[]{1,2}),
                "has_below_zero_retrogen",new DoubleTag(0.5))),log);
        assert log.size() == 1 && log.getFirst().endsWith(": Not a string; Not a string") : log;
        assert normalized.children().get("has_below_zero_retrogen").equals(new ByteTag((byte)1));
        assert ChunkSidecarNbt.elements(normalized.children().get("statuses_to_rerun")).isEmpty();
        log.clear();
        normalized = normalize(new CompoundTag(Map.of("statuses_to_rerun",new IntTag(7))),log);
        assert normalized == null && log.size() == 1;
        assert log.getFirst().contains(": Not a list: 7; No key target_status") : log;
    }

    private static CompoundTag normalize(Tag retrogen, List<String> log) {
        var chunk = new CompoundTag(Map.of("status",new StringTag("full"),"retrogen",retrogen));
        return (CompoundTag)ChunkNbtSnapshot.normalize(chunk,0,1,log::add).children().get("retrogen");
    }
}
