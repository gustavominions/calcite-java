package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Routes read-only ABI calls through the actual RegionScheduler worker/barrier. */
public final class CalciteV1RegionChunkTest {
    private static final long OVERWORLD = 0x0300_0001_0000_0000L, NETHER = OVERWORLD + 1;
    private static final String WORLD = "minecraft:overworld";
    private static final ChunkPos A = new ChunkPos(3, -2), B = new ChunkPos(55, 10);
    private static final long B_HANDLE = 0x0400_0001_0000_0000L, A_HANDLE = B_HANDLE + 1;
    private static final List<CalciteV1ChunkView.World> WORLDS = List.of(
            new CalciteV1ChunkView.World(OVERWORLD, WORLD, 0),
            new CalciteV1ChunkView.World(NETHER, "minecraft:the_nether", 1));
    private CalciteV1RegionChunkTest() {}

    public static void main(String[] args) throws Exception {
        var chunkA = ChunkNbtDocument.createFull(A, -4);
        var chunkB = ChunkNbtDocument.createFull(B, -4);
        var full = Map.of(A, chunkA, B, chunkB);
        var expected = Map.of(A, chunkA.bytes(), B, chunkB.bytes());
        var directory = new CalciteV1ChunkView.Directory(List.of(new CalciteV1ChunkView.Location(WORLD, B)));
        var scratch = new CalciteV1Core.ScratchSequence(43);
        var fullWithoutNbt = new ChunkPos(A.x(), A.z() + 1);
        var visited = new AtomicInteger();
        try (var scheduler = new RegionScheduler<Void>(2)) {
            for (int ticks = 0; ticks < 3; ticks++) {
                int tick = ticks;
                scheduler.tick(new RegionScheduler.Work<>() {
                    @Override public void packets(RegionScheduler.Turn<Void> turn) {}
                    @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot ownership) {}
                    @Override public void world(RegionScheduler.Turn<Void> turn) {
                        if (turn.actor() == RegionLayout.GLOBAL) {
                            try {
                                CalciteV1ChunkView.fromTurn(turn, WORLDS, directory, full, CalciteV1ChunkView.Phase.ORDINARY);
                            } catch (IllegalArgumentException e) { return; }
                            throw new AssertionError("global actor bound as a region");
                        }
                        visited.incrementAndGet();
                        boolean ownsA = turn.layout().owner(0, A.x(), A.z()) == turn.actor();
                        if (ownsA != (turn.layout().regionOfPlayer(tick == 1 ? 7 : 8) == turn.actor()))
                            throw new AssertionError("fixture did not migrate the player anchors");
                        var owner=CalciteV1AdmissionView.Region.forTurn(turn,WORLDS.getFirst());
                        if(owner.ownsPoint(OVERWORLD,A.x()*16+.125,A.z()*16+.25)!=ownsA
                                ||owner.ownsPoint(OVERWORLD,B.x()*16+.125,B.z()*16+.25)==ownsA
                                ||owner.ownsPoint(OVERWORLD,20*16+.5,4*16+.5)
                                ||owner.ownsPoint(NETHER,A.x()*16+.125,A.z()*16+.25))
                            throw new AssertionError("world particle point escaped the published region");
                        var own = ownsA ? A : B;
                        var foreign = ownsA ? B : A;
                        byte[] bytes = expected.get(own);
                        var view = CalciteV1ChunkView.fromTurn(turn, WORLDS, directory, full, CalciteV1ChunkView.Phase.ORDINARY);
                        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, tick, turn.actor());
                        try (var core = core(token, scratch, view)) {
                            var memory = new byte[Math.max(8, bytes.length)];
                            eq(-2, core.dispatch(66, token, memory, 0, own.x(), own.z(), -1));
                            eq(-1, core.dispatch(66, token, memory, OVERWORLD, own.x(), own.z(), -1));
                            eq(-1, core.dispatch(66, token, memory, OVERWORLD, Integer.MAX_VALUE, own.z(), 0));
                            eq(-3, core.dispatch(66, token, memory, OVERWORLD + 33, own.x(), own.z(), 0));
                            eq(-11, core.dispatch(66, token, memory, OVERWORLD, foreign.x(), foreign.z(), 0));
                            eq(-11, core.dispatch(66, token, memory, OVERWORLD, 20, 4, 0)); // unclaimed, global actor
                            eq(-11, core.dispatch(66, token, memory, NETHER, own.x(), own.z(), 0));
                            eq(-9, core.dispatch(66, token, memory, OVERWORLD, own.x() + 1, own.z(), 0));
                            if (word(memory) != 0) throw new AssertionError("refused call wrote output");
                            byte[] world = WORLD.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                            System.arraycopy(world, 0, memory, 0, world.length);
                            eq(0, core.dispatch(51, token, memory, 0, world.length, 0));
                            if (word(memory) != OVERWORLD) throw new AssertionError("spurious world handle");
                            eq(world.length, core.dispatch(52, token, memory, word(memory), 0, memory.length));
                            if (!Arrays.equals(world, Arrays.copyOf(memory, world.length)))
                                throw new AssertionError("wrong turn world name");
                            eq(0, core.dispatch(66, token, memory, OVERWORLD, own.x() | (1L << 32), own.z(), 0));
                            long issued = word(memory);
                            if (issued != (ownsA ? A_HANDLE : B_HANDLE)) throw new AssertionError("unstable directory");
                            eq(0, core.dispatch(67, token, memory, issued, 0));
                            eq(bytes.length, core.dispatch(8, token, memory, word(memory), 0, -1, 0, memory.length));
                            if (!Arrays.equals(bytes, Arrays.copyOf(memory, bytes.length))) throw new AssertionError("wrong NBT");
                            if (tick > 1 || ownsA) eq(-11, core.dispatch(67, token, memory, ownsA ? B_HANDLE : A_HANDLE, 0));
                        }
                        if (ownsA) {
                            var snapshotWithoutNbt = CalciteV1ChunkView.fromTurn(turn, WORLDS, directory,
                                    java.util.Set.of(A, B, fullWithoutNbt), full, CalciteV1ChunkView.Phase.ORDINARY);
                            try (var core = core(token, scratch, snapshotWithoutNbt)) {
                                byte[] out = new byte[8];
                                eq(0, core.dispatch(66, token, out, OVERWORLD, fullWithoutNbt.x(), fullWithoutNbt.z(), 0));
                                eq(-9, core.dispatch(67, token, out, word(out), 0));
                            }
                        }
                        try (var mob = core(token, scratch, CalciteV1ChunkView.fromTurn(
                                turn, WORLDS, directory, full, CalciteV1ChunkView.Phase.MOB_AI));
                             var permission = core(token, scratch, CalciteV1ChunkView.fromTurn(
                                turn, WORLDS, directory, full, CalciteV1ChunkView.Phase.PERMISSION))) {
                            byte[] out = new byte[8];
                            eq(-11, mob.dispatch(66, token, out, OVERWORLD, foreign.x(), foreign.z(), 0));
                            eq(-6, mob.dispatch(66, token, out, OVERWORLD, own.x(), own.z(), 0));
                            eq(-6, permission.dispatch(66, token, out, OVERWORLD, foreign.x(), foreign.z(), 0));
                        }
                    }
                    @Override public RegionScheduler.Placement barrier() {
                        var p = tick == 0 ? A : B;
                        var q = tick == 0 ? B : A;
                        return new RegionScheduler.Placement(List.of(
                                new RegionLayout.Player(7, 0, p.x(), p.z(), 1, 0),
                                new RegionLayout.Player(8, 0, q.x(), q.z(), 1, 1)), List.of());
                    }
                });
            }
        }
        eq(4, visited.get());
        if (!directory.snapshot().equals(List.of(new CalciteV1ChunkView.Location(WORLD, B),
                new CalciteV1ChunkView.Location(WORLD, A), new CalciteV1ChunkView.Location(WORLD, fullWithoutNbt)))) throw new AssertionError("directory order changed");
        System.out.println("CalciteV1RegionChunkTest: ok (two actual actors, refusal and lookup, migration, stable handles)");
    }
    private static CalciteV1Core core(CalciteV1.ContextToken token, CalciteV1Core.ScratchSequence sequence,
                                     CalciteV1ChunkView view) {
        return new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), "region-fixture", new byte[0], new byte[0], view, sequence);
    }
    private static long word(byte[] bytes) { return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong(); }
    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + " got " + actual);
    }
}
