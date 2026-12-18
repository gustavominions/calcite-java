package calcite.world;

import calcite.wire.PacketWriter;
import calcite.world.LightSectionTopology.Section;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Live section, block, source, light layer and packet operations for original rig probe v1. */
public final class LightOracle {
    private static final LightStates STATES = LightStates.vanilla26_4_1();
    private static final int CHUNKS = 1000;
    private static final int LOW = -CHUNKS * 16, HIGH = CHUNKS * 16 + 15;
    private final Map<ChunkPos, WorldChunk> chunks = new HashMap<>();
    private final Map<ChunkPos, SkyLightSources> sources = new HashMap<>();
    private final WorldLighting light;
    private final int minY, top, sections;

    private LightOracle(int minY, int sections, boolean sky) {
        light = new WorldLighting(minY, sections, sky, STATES, chunks::get, sources::get);
        this.minY = minY;
        this.sections = sections;
        top = minY + sections * 16 - 1;
    }

    public static byte[] run(Map<String, Object> input) throws IOException {
        int minY = number(input.get("min_y")), sections = number(input.get("sections"));
        boolean sky = flag(number(input.get("sky")));
        var scenario = new LightOracle(minY, sections, sky);
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        int index = 0;
        for (var raw : list(input.get("ops"))) {
            var op = new Op(list(raw), index++);
            scenario.apply(op, out);
        }
        return bytes.toByteArray();
    }

    private void apply(Op a, DataOutputStream out) throws IOException {
        switch (a.name()) {
            case "chunk" -> {
                a.expect(2);
                var p = a.column(1);
                if (chunks.containsKey(p)) throw a.error("duplicate chunk");
                var data = new WorldChunk(minY, sections, ChunkProperties.vanilla26_4_1());
                chunks.put(p, data);
                sources.put(p, new SkyLightSources(data, STATES));
            }
            case "fill" -> {
                a.expect(7);
                BlockPos lo = a.block(1, minY, top);
                int x1 = a.within(4, lo.x(), lo.x() + 255), y1 = a.within(5, lo.y(), top), z1 = a.within(6, lo.z(), lo.z() + 255);
                int state = a.state(7);
                for (int y = lo.y(); y <= y1; y++) for (int x = lo.x(); x <= x1; x++) for (int z = lo.z(); z <= z1; z++)
                    place(new BlockPos(x, y, z), state, false);
            }
            case "random" -> {
                a.expect(10);
                boolean tell = a.flag(1);
                var draws = new Draws(a.seed(2));
                int count = a.within(3, 0, 1 << 20);
                int[] ids = list(a.args.get(4)).stream().mapToInt(LightOracle::state).toArray();
                if (ids.length == 0) throw a.error("no state IDs");
                BlockPos lo = a.block(5, minY, top);
                int x1 = a.within(8, lo.x(), lo.x() + 255), y1 = a.within(9, lo.y(), top), z1 = a.within(10, lo.z(), lo.z() + 255);
                for (int i = 0; i < count; i++) {
                    int x = lo.x() + draws.next() % (x1 - lo.x() + 1), y = lo.y() + draws.next() % (y1 - lo.y() + 1),
                            z = lo.z() + draws.next() % (z1 - lo.z() + 1);
                    place(new BlockPos(x, y, z), ids[draws.next() % ids.length], tell);
                }
            }
            case "set" -> {
                a.expect(4);
                out.writeInt(place(a.block(1, minY, top), a.state(4), true));
            }
            case "sources" -> {
                a.expect(2);
                var source = sources.get(a.column(1));
                if (source == null) throw a.error("no chunk for sky sources");
                source.fillFrom();
            }
            case "sections" -> {
                a.expect(2);
                light.initializeChunkSections(a.column(1));
            }
            case "status" -> {
                a.expect(4);
                light.updateSectionStatus(section(a, 1), a.flag(4));
            }
            case "enable" -> {
                a.expect(3);
                light.setLightEnabled(a.column(1), a.flag(3));
            }
            case "retain" -> {
                a.expect(3);
                light.retainData(a.column(1), a.flag(3));
            }
            case "propagate" -> {
                a.expect(2);
                light.propagateChunk(a.column(1));
            }
            case "check" -> {
                a.expect(3);
                light.checkBlock(a.block(1, minY - 16, top + 16));
            }
            case "queue" -> {
                a.expect(6);
                NibbleLayer data = switch (a.within(5, 0, 2)) {
                    case 0 -> null;
                    case 1 -> new NibbleLayer(a.within(6, 0, 15));
                    default -> {
                        var draws = new Draws(a.seed(6));
                        byte[] src = new byte[NibbleLayer.BYTE_SIZE];
                        for (int i = 0; i < src.length; i++) src[i] = (byte) draws.next();
                        yield NibbleLayer.fromBytes(src);
                    }
                };
                light.queueSectionData(a.flag(1), section(a, 2), data);
            }
            case "run" -> { a.expect(0); out.writeInt(light.runLightUpdates().drainedEntries()); }
            case "work" -> { a.expect(0); out.writeBoolean(light.hasLightWork()); }
            case "on" -> { a.expect(2); out.writeBoolean(light.lightEnabled(a.column(1))); }
            case "value" -> { a.expect(4); out.writeByte(light.lightValue(a.flag(1), a.block(2, minY - 64, top + 64))); }
            case "layer" -> {
                a.expect(4);
                NibbleLayer layer = light.dataForPacket(a.flag(1), section(a, 2)).orElse(null);
                if (layer == null) out.writeByte(0);
                else if (layer.isEmpty()) out.writeByte(1);
                else { out.writeByte(2); out.write(layer.toBytes()); }
            }
            case "light" -> {
                a.expect(2);
                var w = new PacketWriter();
                light.lightData(a.column(1)).write(w);
                out.writeInt(w.size());
                out.write(w.toByteArray());
            }
            default -> throw a.error("unknown light operation");
        }
    }

    private int place(BlockPos p, int id, boolean tell) {
        WorldChunk chunk = chunks.get(p.chunk());
        if (chunk == null) throw new IllegalArgumentException("no chunk at " + p.chunk());
        return tell ? light.editBlock(p, id) : chunk.setBlock(p.x() & 15, p.y(), p.z() & 15, id);
    }

    private Section section(Op op, int i) {
        return new Section(op.within(i, -CHUNKS, CHUNKS), op.within(i + 1, (minY >> 4) - 1, (top >> 4) + 1),
                op.within(i + 2, -CHUNKS, CHUNKS));
    }

    private record Op(List<?> args, int index) {
        String name() {
            if (args.isEmpty() || !(args.getFirst() instanceof String name)) throw error("invalid light operation");
            return name;
        }
        void expect(int count) {
            if (args.size() != count + 1) throw error("wrong number of arguments for " + name());
        }
        int within(int at, int min, int max) {
            int value = number(args.get(at));
            if (value < min || value > max) throw error("argument " + at + " outside " + min + " to " + max);
            return value;
        }
        BlockPos block(int at, int minY, int top) {
            return new BlockPos(within(at, LOW, HIGH), within(at + 1, minY, top), within(at + 2, LOW, HIGH));
        }
        ChunkPos column(int at) { return new ChunkPos(within(at, -CHUNKS, CHUNKS), within(at + 1, -CHUNKS, CHUNKS)); }
        int state(int at) { return LightOracle.state(args.get(at)); }
        boolean flag(int at) { return within(at, 0, 1) != 0; }
        long seed(int at) {
            if (!(args.get(at) instanceof String str)) throw error("expected a decimal seed string");
            return Long.parseLong(str);
        }
        IllegalArgumentException error(String message) { return new IllegalArgumentException("operation " + index + ": " + message); }
    }

    private static int state(Object value) {
        int state = number(value);
        if (state < 0 || state >= STATES.stateCount()) throw new IllegalArgumentException("invalid block state ID");
        return state;
    }

    private static boolean flag(int n) {
        if (n == 0 || n == 1) return n == 1;
        throw new IllegalArgumentException("expected 0 or 1");
    }

    private static int number(Object value) {
        if (!(value instanceof Long n)) throw new IllegalArgumentException("expected integer");
        return Math.toIntExact(n);
    }

    private static List<?> list(Object value) {
        if (!(value instanceof List<?> values)) throw new IllegalArgumentException("expected array");
        return values;
    }

    private static final class Draws {
        private long state;
        Draws(long seed) { state = seed; }
        int next() { state = state * 6364136223846793005L + 1442695040888963407L; return (int) (state >>> 33); }
    }
}
