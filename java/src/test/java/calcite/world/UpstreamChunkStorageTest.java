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
        partialRetrogen();
        System.out.println("UpstreamChunkStorageTest: staged sidecars, partial retrogen and diagnostics");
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
