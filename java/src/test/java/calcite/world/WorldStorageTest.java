package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Random;

public final class WorldStorageTest {
    public static void main(String[] args) throws Exception {
        coordinates(); layers(); palette(); compression(); region(); flatTerrain();
        System.out.println("WorldStorageTest: positions, light, palette, compression, region, terrain");
    }
    private static void coordinates() {
        for (BlockPos p : new BlockPos[]{
                new BlockPos(0, 0, 0), new BlockPos(-1, -64, -17),
                new BlockPos(33_554_431, 2047, -33_554_432)}) {
            check(p.equals(BlockPos.unpack(p.pack())), "BlockPos packing");
        }
        check(new BlockPos(-1, -64, -17).chunk().equals(new ChunkPos(-1, -2)), "negative chunks");
        ChunkPos p = new ChunkPos(-1, Integer.MIN_VALUE);
        check(p.equals(ChunkPos.unpack(p.pack())), "ChunkPos packing");
        check(ChunkPos.containing(-.001, -16.01).equals(new ChunkPos(-1, -2)), "fractional floor");
        check(new ChunkPos(-1, -1).regionIndex() == 1023, "negative region index");
        double eps = 1e-5f;
        var clamped = new BlockPos(-5, 2, 3).clampLocationWithin(-9, 2.5, 10);
        check(clamped.equals(new BlockPos.Point(-5 + eps, 2.5, 4 - eps)), "vanilla clamped boundary");
    }
    private static void layers() {
        NibbleLayer missing = new NibbleLayer(0), zero = NibbleLayer.fromBytes(new byte[2048]);
        check(missing.isEmpty() && !zero.isEmpty() && !zero.hasLight(), "allocated zero is not absent");
        zero.set(0, 2); zero.set(1, 9);
        check((zero.toBytes()[0] & 255) == 0x92, "low nibble first");
        zero.setSlice(3, 7);
        check(zero.get(5, 3, 9) == 7 && zero.get(5, 4, 9) == 0, "layer index");
        check(zero.repeatFirst().get(1, 15, 0) == 9, "sky repeat");
        NibbleLayer original = zero.copy();
        zero.set(0, 0);
        check(original.get(0) == 2, "copy isolates updates");
    }
    private static void palette() {
        int[] entries = new int[4096];
        PackedPalette single = PackedPalette.blocks(entries);
        check(single.bits() == 0 && single.words().length == 0, "uniform all-air section");
        for (int i = 0; i < entries.length; i++) entries[i] = i % 17;
        PackedPalette p = PackedPalette.blocks(entries);
        check(p.bits() == 5 && p.words().length == 342, "five-bit no-straddle disk storage");
        PackedPalette reloaded = PackedPalette.read(4096, 5, p.palette(), p.words());
        for (int i = 0; i < entries.length; i++) check(reloaded.get(i) == entries[i], "packed palette value");
        try {
            PackedPalette.read(2, 1, new int[]{1, 1}, new long[]{0});
            throw new AssertionError("accepted invalid palette");
        } catch (IllegalArgumentException expected) {}
    }
    private static void compression() throws Exception {
        byte[] raw = new byte[130_000];
        new Random(449).nextBytes(raw);
        for (var codec : AnvilCompression.values()) check(Arrays.equals(raw, codec.decompress(codec.compress(raw))), codec.name());
        byte[] lz4 = AnvilCompression.LZ4.compress(raw);
        lz4[21] ^= 1;
        expectIo(() -> AnvilCompression.LZ4.decompress(lz4));
    }
    private static void region() throws Exception {
        Path dir = Files.createTempDirectory("java-anvil-test");
        try {
            ChunkPos a = new ChunkPos(-1, -1), b = new ChunkPos(-2, -5), external = new ChunkPos(-5, -3);
            byte[] nbt = {10, 0, 0, 0}; // named-root empty compound
            byte[] oversize = new byte[256 * 4096];
            new Random(17).nextBytes(oversize);
            try (AnvilRegionFile r = AnvilRegionFile.open(dir, -1, -1, true)) {
                check(r.read(a).isEmpty(), "empty region");
                r.write(a, nbt, AnvilCompression.DEFLATE, 17);
                r.write(b, nbt, AnvilCompression.LZ4, 18);
                ByteBuffer header = ByteBuffer.wrap(Files.readAllBytes(dir.resolve(a.regionFilename())));
                check((header.getInt(a.regionIndex() * 4) >>> 8) == 2, "first allocation after header");
                check((header.getInt(b.regionIndex() * 4) >>> 8) == 3, "second allocation");
                r.write(a, nbt, AnvilCompression.GZIP, 19);
                header = ByteBuffer.wrap(Files.readAllBytes(dir.resolve(a.regionFilename())));
                check((header.getInt(a.regionIndex() * 4) >>> 8) == 4, "replacement reserves before freeing");
                r.write(external, oversize, AnvilCompression.STORED, 20);
                check(Files.size(dir.resolve(external.externalFilename())) == oversize.length, "external sidecar");
                header = ByteBuffer.wrap(Files.readAllBytes(dir.resolve(a.regionFilename())));
                int off = (header.getInt(external.regionIndex() * 4) >>> 8) * 4096;
                check(header.getInt(off) == 1 && (header.get(off + 4) & 255) == 0x83, "external stub");
                try { r.read(new ChunkPos(0, -1)); throw new AssertionError("aliased foreign region"); }
                catch (IllegalArgumentException expected) {}
            }
            var nextExternal = new byte[oversize.length];
            new Random(18).nextBytes(nextExternal);
            check(AnvilCompression.DEFLATE.compress(nextExternal).length + 5 > 255 * 4096, "fixture stays external");
            var regionPath = dir.resolve(external.regionFilename());
            var sidecarPath = dir.resolve(external.externalFilename());
            var priorRegion = Files.readAllBytes(regionPath);
            var priorSidecar = Files.readAllBytes(sidecarPath);
            try (var r = AnvilRegionFile.open(dir, -1, -1, true)) {
                expectIo(() -> r.write(external, nextExternal, AnvilCompression.DEFLATE, 50));
                check(Arrays.equals(priorRegion, Files.readAllBytes(regionPath))
                        && Arrays.equals(priorSidecar, Files.readAllBytes(sidecarPath)), "unsafe codec change writes nothing");
                check(r.timestamp(external) == 20 && Arrays.equals(r.read(external).orElseThrow(), oversize),
                        "preflight refusal leaves the old slot readable and the handle usable");
                r.write(external, nextExternal, AnvilCompression.STORED, 50);
            }
            try (AnvilRegionFile r = AnvilRegionFile.open(dir, -1, -1, false)) {
                check(r.timestamp(a) == 19 && r.timestamp(b) == 18, "reopen timestamp");
                check(Arrays.equals(r.read(a).orElseThrow(), nbt), "reopen gzip");
                check(Arrays.equals(r.read(b).orElseThrow(), nbt), "reopen LZ4");
                check(r.timestamp(external) == 50 && Arrays.equals(r.read(external).orElseThrow(), nextExternal),
                        "same-codec external replacement survives reopening");
                r.write(external, nbt, AnvilCompression.DEFLATE, 51);
                check(!Files.exists(dir.resolve(external.externalFilename())), "inline replacement removes sidecar");
                r.write(b, nextExternal, AnvilCompression.DEFLATE, 52);
                check(Files.exists(dir.resolve(b.externalFilename())) && Arrays.equals(r.read(b).orElseThrow(), nextExternal),
                        "inline to external can use a different codec");
                r.clear(external, 52);
                check(r.read(external).isEmpty() && r.timestamp(external) == 52, "clear updates timestamp");
            }
            Path corrupted = dir.resolve("r.0.0.mca");
            ByteBuffer fake = ByteBuffer.allocate(8192).putInt(0, (1 << 8) | 1);
            Files.write(corrupted, fake.array());
            try (AnvilRegionFile r = AnvilRegionFile.open(dir, 0, 0, false)) {
                check(!r.diagnostics().isEmpty() && !r.hasChunk(new ChunkPos(0, 0)), "reject header overwrite");
                expectIo(() -> r.write(new ChunkPos(0, 0), nbt, AnvilCompression.STORED));
            }
        } finally {
            try (var walk = Files.walk(dir)) { for (Path file : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(file); }
        }
    }
    private static void flatTerrain() {
        FlatTerrain flat = new FlatTerrain(-64, 384, new int[]{1, 2, 3}, state -> state != 3, state -> state == 1);
        check(flat.state(15, -64, 15) == 1 && flat.state(0, -62, 0) == 0, "flat adjusts non-blocking layers");
        check(flat.worldSurface() == -62 && flat.oceanFloor() == -63, "flat heightmaps");
        check(flat.section(-4).get(256) == 2, "flat section palette");
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    @FunctionalInterface private interface IO { void run() throws IOException; }
    private static void expectIo(IO action) throws Exception {
        try { action.run(); throw new AssertionError("expected IOException"); } catch (IOException expected) {}
    }
}
