package calcite.world;

import calcite.runtime.PlayerPlacement;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Portable operation replay for vanilla's spawn finder over real Java chunk/heightmap objects. */
public final class SpawnOracle {
    private SpawnOracle() {}
    private static final int CHUNKS = 1000, Y_MIN = -64, Y_MAX = 319, SECTIONS = 24;
    private static final int H_MIN = -CHUNKS * 16, H_MAX = CHUNKS * 16 + 15;

    private record Operation(List<?> args, int index, String name) {
        void expect(int count) {
            if (args.size() != count + 1) throw error(name + " needs " + count + " arguments");
        }
        int bound(int i, int lo, int hi) {
            int value = int32(args.get(i), this, i);
            if (value < lo || value > hi) throw error("argument " + i + " must be from " + lo + " to " + hi);
            return value;
        }
        int horizontal(int i) { return bound(i, H_MIN, H_MAX); }
        int playerY(int i) { return bound(i, Y_MIN - 64, Y_MAX + 64); }
        long seed() {
            if (!(args.get(1) instanceof String text)) throw error("seed must be a decimal string");
            try { return Long.parseLong(text); }
            catch (NumberFormatException e) { throw error("seed must be a decimal long"); }
        }
        IllegalArgumentException error(String message) {
            return new IllegalArgumentException("operation " + index + ": " + message);
        }
    }

    private static final class World {
        final HashMap<Long, WorldChunk> chunks = new HashMap<>();
        final SpawnTerrain terrain = new SpawnTerrain(this::chunk);
        final ChunkProperties properties = ChunkProperties.vanilla26_4_1();

        WorldChunk chunk(int cx, int cz) {
            return chunks.get(new ChunkPos(cx, cz).pack());
        }
        WorldChunk column(Operation op, int x, int z) {
            var chunk = chunk(x >> 4, z >> 4);
            if (chunk == null) throw op.error("no chunk at " + (x >> 4) + ", " + (z >> 4));
            return chunk;
        }
        void add(Operation op, int cx, int cz) {
            long key = new ChunkPos(cx, cz).pack();
            if (chunks.containsKey(key)) throw op.error("chunk already exists");
            chunks.put(key, new WorldChunk(Y_MIN, SECTIONS, properties));
        }
        void set(Operation op, int x, int y, int z, int state) {
            column(op, x, z).setBlock(x & 15, y, z & 15, state);
        }
    }

    private static final class Draw {
        private long state;
        Draw(long seed) { this.state = seed; }
        int next() {
            state = state * 6364136223846793005L + 1442695040888963407L;
            return (int)(state >>> 33);
        }
    }

    public static byte[] run(Map<String, Object> input) throws IOException {
        if (!(input.get("ops") instanceof List<?> cases)) throw new IllegalArgumentException("ops must be an array");
        var world = new World();
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        for (int i = 0; i < cases.size(); i++) {
            if (!(cases.get(i) instanceof List<?> args) || args.isEmpty() || !(args.getFirst() instanceof String name)) {
                throw new IllegalArgumentException("operation " + i + " must be a non-empty array named by a string");
            }
            var op = new Operation(args, i, name);
            switch (name) {
                case "chunk" -> {
                    op.expect(2);
                    world.add(op, op.bound(1, -CHUNKS, CHUNKS), op.bound(2, -CHUNKS, CHUNKS));
                }
                case "fill" -> fill(op, world);
                case "random" -> random(op, world);
                case "respawn" -> {
                    op.expect(2);
                    int x = op.horizontal(1), z = op.horizontal(2);
                    world.column(op, x, z);
                    var at = world.terrain.respawnPosition(x, z);
                    out.writeBoolean(at.isPresent());
                    if (at.isPresent()) {
                        var block = at.get();
                        out.writeInt(block.x());
                        out.writeInt(block.y());
                        out.writeInt(block.z());
                    }
                }
                case "fits" -> {
                    op.expect(3);
                    out.writeBoolean(world.terrain.fits(op.horizontal(1), op.playerY(2), op.horizontal(3)));
                }
                case "fixup" -> {
                    op.expect(3);
                    int x = op.horizontal(1), y = op.playerY(2), z = op.horizontal(3);
                    place(out, x, world.terrain.fixupHeight(x, y, z, Y_MIN, Y_MAX), z);
                }
                case "search" -> search(op, world, out);
                default -> throw op.error("unknown operation " + name);
            }
        }
        return bytes.toByteArray();
    }

    private static void fill(Operation op, World world) {
        op.expect(7);
        int x0 = op.horizontal(1), y0 = op.bound(2,Y_MIN,Y_MAX), z0 = op.horizontal(3);
        int x1 = op.bound(4,x0,x0+255), y1 = op.bound(5,y0,Y_MAX), z1 = op.bound(6,z0,z0+255);
        int state = op.bound(7, 0, world.properties.stateCount()-1);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) world.set(op, x, y, z, state);
            }
        }
    }

    private static void random(Operation op, World world) {
        op.expect(9);
        var draws = new Draw(op.seed());
        int count = op.bound(2,0,1<<20);
        if (!(op.args().get(3) instanceof List<?> raw) || raw.isEmpty()) {
            throw op.error("state list must be nonempty");
        }
        int[] states = new int[raw.size()];
        for (int i = 0; i < states.length; i++) {
            states[i] = int32(raw.get(i), op, 3);
            if (states[i] < 0 || states[i] >= world.properties.stateCount()) throw op.error("invalid state ID");
        }
        int x0 = op.horizontal(4), y0 = op.bound(5,Y_MIN,Y_MAX), z0 = op.horizontal(6);
        int x1 = op.bound(7,x0,x0+255), y1 = op.bound(8,y0,Y_MAX), z1 = op.bound(9,z0,z0+255);
        for (int i = 0; i < count; i++) {
            int x = x0 + draws.next() % (x1 - x0 + 1);
            int y = y0 + draws.next() % (y1 - y0 + 1);
            int z = z0 + draws.next() % (z1 - z0 + 1);
            world.set(op, x, y, z, states[draws.next() % states.length]);
        }
    }

    private static void search(Operation op, World world, DataOutputStream out) throws IOException {
        op.expect(5);
        int x = op.horizontal(1), y = op.playerY(2), z = op.horizontal(3);
        int radius = op.bound(4,0,64), offset = op.bound(5,0,PlayerPlacement.candidateCount(radius)-1);
        var walk = new PlayerPlacement.Walk(new BlockPos(x, y, z), radius, offset);
        var tickets = new ArrayList<ChunkPos>();
        BlockPos location;
        for (;;) {
            var candidate = walk.next();
            world.column(op, candidate.x(), candidate.z());
            tickets.add(new ChunkPos(candidate.x() >> 4, candidate.z() >> 4));
            if (candidate.fallback()) {
                location = new BlockPos(x, world.terrain.fixupHeight(x, y, z, Y_MIN, Y_MAX), z);
                break;
            }
            var safe = world.terrain.safeColumnY(candidate.x(), candidate.z());
            if (safe.isPresent()) {
                location = new BlockPos(candidate.x(), safe.getAsInt(), candidate.z());
                break;
            }
        }
        out.writeInt(tickets.size());
        for (var ticket : tickets) {
            out.writeInt(ticket.x());
            out.writeInt(ticket.z());
        }
        place(out, location.x(), location.y(), location.z());
    }

    private static void place(DataOutputStream out, int x, int y, int z) throws IOException {
        out.writeDouble(x + 0.5);
        out.writeDouble(y);
        out.writeDouble(z + 0.5);
    }

    private static int int32(Object value, Operation op, int index) {
        if (!(value instanceof Long n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) {
            throw op.error("argument " + index + " must be an int");
        }
        return n.intValue();
    }
}
