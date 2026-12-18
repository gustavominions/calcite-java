package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Standalone port of baseline HostBox's REGION chunk-NBT scratch lifecycle. */
public final class CalciteV1ChunkScratchTest {
    private static final String WORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final ChunkPos MAIN = new ChunkPos(3, -2), MISSING = new ChunkPos(8, 9),
            REMOTE = new ChunkPos(8, 10);
    private static final long FIRST_CHUNK = 0x0400_0001_0000_0000L;
    private static final byte[] FIXTURE = HexFormat.of().parseHex("0a000003000478506f73000000030300047a506f73fffffffe00");
    private CalciteV1ChunkScratchTest() {}

    public static void main(String[] args) throws Exception {
        var binding = view(ChunkNbtDocument.read(FIXTURE), true);
        var sequence = new CalciteV1Core.ScratchSequence(0xffff_ffffL);
        var region = token(CalciteV1.Scope.REGION, 5);
        byte[] memory = new byte[96];
        Arrays.fill(memory, (byte) 0x35);
        long first;
        try (var host = core(region, binding, sequence)) {
            eq(-2, host.dispatch(67, region, memory, 0, -1));
            eq(-1, host.dispatch(67, region, memory, FIRST_CHUNK | 44, 89));
            eq(-3, host.dispatch(67, region, memory, FIRST_CHUNK | 44, 0));
            eq(-3, host.dispatch(67, region, memory, FIRST_CHUNK | (1L << 33), 0));
            eq(-9, host.dispatch(67, region, memory, FIRST_CHUNK | 1, 0));
            eq(-11, host.dispatch(67, region, memory, FIRST_CHUNK | 2, 0));
            eq(-11, host.dispatch(67, region, memory, FIRST_CHUNK | 3, 0));
            eq(-9, host.dispatch(67, region, memory, FIRST_CHUNK | 4, 0));
            eq(-3, host.dispatch(67, region, memory, FIRST_CHUNK | 5, 0));
            if (memory[0] != 0x35) throw new AssertionError("failed call wrote output");
            eq(0, host.dispatch(67, region, memory, FIRST_CHUNK, 88));
            first = word(memory, 88);
            if (first != 0x0880_0001_0000_0000L) throw new AssertionError("scratch sequence carry or LE storage");
            eq(FIXTURE.length, host.dispatch(8, region, memory, first, 0, 0xffff_ffffL, 0, 8));
            eq(0, host.dispatch(9, region, memory, first));
            eq(-3, host.dispatch(8, region, memory, first, 0, 1, 0, 1));
            eq(-3, host.dispatch(9, region, memory, first));
            eq(FIXTURE.length, host.dispatch(135, region, memory, 0, 64));
            if (!Arrays.equals(FIXTURE, Arrays.copyOf(memory, FIXTURE.length)))
                throw new AssertionError("scratch changed named-root NBT");
            var decoded = ChunkNbtDocument.read(Arrays.copyOf(memory, FIXTURE.length));
            if (!MAIN.equals(decoded.position())) throw new AssertionError("wrong decoded chunk");
        }
        var nextRegion = token(CalciteV1.Scope.REGION, 6);
        try (var next = core(nextRegion, binding, sequence)) {
            eq(-8, next.dispatch(8, region, memory, first, 0, 1, 0, 1));
            eq(-3, next.dispatch(8, nextRegion, memory, first, 0, 1, 0, 1));
            eq(-9, next.dispatch(135, nextRegion, memory, 0, memory.length));
            eq(0, next.dispatch(67, nextRegion, memory, FIRST_CHUNK, 0));
            if (word(memory, 0) == first) throw new AssertionError("old buffer handle reused");
        }
        try (var noBinding = core(region, null, null);
             var badPhase = core(region, view(ChunkNbtDocument.read(FIXTURE), false), sequence)) {
            eq(-4, noBinding.dispatch(67, region, memory, FIRST_CHUNK, 0));
            eq(-6, badPhase.dispatch(67, region, memory, FIRST_CHUNK, 0));
        }
        var global = token(CalciteV1.Scope.GLOBAL, 7);
        try (var wrongScope = core(global, binding, sequence)) {
            eq(-5, wrongScope.dispatch(67, global, memory, 0, -1)); // gate precedes decoding
        }
        budget(region, sequence);
        System.out.println("CalciteV1ChunkScratchTest: ok (named NBT, scoped handles, free/expiry, cumulative quota)");
    }

    private static void budget(CalciteV1.ContextToken region, CalciteV1Core.ScratchSequence sequence) throws Exception {
        var fields = new LinkedHashMap<>(ChunkNbtDocument.read(FIXTURE).tag().children());
        byte[] piece = new byte[900_000];
        var array = new NbtCodec.ByteArrayTag(piece);
        fields.put("payload", new NbtCodec.ListTag(7, java.util.Collections.nCopies(5, array)));
        byte[] encoded = NbtCodec.writeNamed(new NbtCodec.Named("", new NbtCodec.CompoundTag(fields)));
        var bigChunk = ChunkNbtDocument.read(encoded);
        byte[] ptr = new byte[8];
        try (var host = core(region, view(bigChunk, true), sequence)) {
            eq(0, host.dispatch(67, region, ptr, FIRST_CHUNK, 0));
            long handle = word(ptr, 0);
            eq(0, host.dispatch(9, region, ptr, handle));
            eq(-15, host.dispatch(67, region, ptr, FIRST_CHUNK, 0)); // free doesn't refund the cumulative quota
            if (word(ptr, 0) != handle) throw new AssertionError("budget failure wrote output");
        }
        // Fresh invocation gets its own budget and reads a normal document from the Anvil codec too.
        try (var host = core(region, view(ChunkNbtDocument.createFull(MAIN, -4), true), sequence)) {
            eq(0, host.dispatch(67, region, ptr, FIRST_CHUNK, 0));
            long handle = word(ptr, 0);
            byte[] full = ChunkNbtDocument.createFull(MAIN, -4).bytes();
            var out = new byte[full.length];
            eq(full.length, host.dispatch(8, region, out, handle, 0, -1, 0, full.length));
            if (!Arrays.equals(full, out)) throw new AssertionError("read changed actual codec output");
        }
    }

    private static CalciteV1ChunkView view(ChunkNbtDocument full, boolean phase) {
        return new CalciteV1ChunkView(List.of(
                new CalciteV1ChunkView.Location(WORLD, MAIN), new CalciteV1ChunkView.Location(WORLD, MISSING),
                new CalciteV1ChunkView.Location(WORLD, REMOTE), new CalciteV1ChunkView.Location(NETHER, MAIN),
                new CalciteV1ChunkView.Location("missing:world", MAIN),
                new CalciteV1ChunkView.Location(WORLD, new ChunkPos(Integer.MAX_VALUE, 0))),
                Set.of(WORLD, NETHER), WORLD, Set.of(MAIN, MISSING), Map.of(MAIN, full), phase);
    }

    private static CalciteV1.ContextToken token(CalciteV1.Scope scope, int n) {
        return CalciteV1.ContextToken.make(scope, false, n, 1);
    }

    private static CalciteV1Core core(CalciteV1.ContextToken token, CalciteV1ChunkView view, CalciteV1Core.ScratchSequence rng) {
        return new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), "chunk-fixture", new byte[0], new byte[0], view, rng);
    }

    private static long word(byte[] memory, int offset) {
        return ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).getLong(offset);
    }
    private static void eq(int expected, int actual) {
        if (actual != expected) throw new AssertionError("expected " + expected + " got " + actual);
    }
}
