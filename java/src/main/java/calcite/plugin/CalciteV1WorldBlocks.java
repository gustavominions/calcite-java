package calcite.plugin;

import calcite.game.BlockPos;
import calcite.runtime.TicketedStockLevel;
import calcite.runtime.LivePlayWorld;
import calcite.world.LiveChunkEditor;
import calcite.world.ChunkPos;
import calcite.world.ChunkProperties;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldChunk;
import calcite.world.SavedChunkFeed.LoadedChunk;
import calcite.wire.NbtCodec;
import static calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * ABI world access to already held columns. No guest request loads or generates a chunk.
 * The host supplies live levels and their actual build bounds on the world owner thread.
 */
public final class CalciteV1WorldBlocks {
    private static final int BAD_ARGUMENT = -1, STALE = -3, NOT_FOUND = -9, OUT_OF_REGION = -11,
            IO_ERROR = -17, BUDGET = -15, UNSUPPORTED = -4, INTERNAL = -19;
    private static final int MAX_WRITES = 32768, MAX_LIVE_CHANGES = 256;
    private static final int VOID_AIR = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:void_air"));
    private static final ChunkProperties PROPERTIES = ChunkProperties.vanilla26_4_1();
    private static final WorldChunk.Heightmap[] HEIGHTS = WorldChunk.Heightmap.values();
    private final Thread owner = Thread.currentThread();
    private final LongFunction<World> worlds;
    private final Supplier<CalciteV1WorldView> directory;
    private final CalciteV1StockChunkRecords chunkRecords;

    public record World(TicketedStockLevel level, int minY, int maxY, LivePlayWorld live) {
        public World(TicketedStockLevel level, int minY, int maxY) { this(level, minY, maxY, null); }
        public World {
            Objects.requireNonNull(level);
            if ((minY & 15) != 0 || (maxY & 15) != 0 || minY >= maxY)
                throw new IllegalArgumentException("invalid world build bounds");
            if (live != null && !live.owns(level)) throw new IllegalArgumentException("different live level");
        }
        /** Bounds of the three stock dimensions supported by TicketedStockLevel. */
        public static World stock(TicketedStockLevel level, String dimension) {
            return stock(level, dimension, null);
        }
        public static World stock(TicketedStockLevel level, String dimension, LivePlayWorld live) {
            return switch (dimension) {
                case "minecraft:overworld" -> new World(level, -64, 320, live);
                case "minecraft:the_nether", "minecraft:the_end" -> new World(level, 0, 256, live);
                default -> throw new IllegalArgumentException("unsupported stock dimension");
            };
        }
    }

    /** The resolver returns null for a stale or unavailable world handle. */
    public CalciteV1WorldBlocks(LongFunction<World> worlds) { this(worlds, () -> null); }

    /** Optionally publish the authoritative world-name directory alongside regional reads. */
    public CalciteV1WorldBlocks(LongFunction<World> worlds, Supplier<CalciteV1WorldView> directory) {
        this(worlds,directory,null);
    }

    CalciteV1WorldBlocks(LongFunction<World> worlds, Supplier<CalciteV1WorldView> directory,
                         CalciteV1StockChunkRecords chunkRecords) {
        this.chunkRecords = chunkRecords;
        this.worlds = Objects.requireNonNull(worlds);
        this.directory = Objects.requireNonNull(directory);
    }

    void settleChunkRecords(CalciteV1DataService data) {
        if (chunkRecords != null) chunkRecords.settle(data);
    }

    CalciteV1WorldView directory() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("foreign world owner");
        return directory.get();
    }

    record Read(int status, byte[] bytes) {
        static Read fail(int status) { return new Read(status, new byte[0]); }
        static Read ok(byte[] bytes) { return new Read(0, bytes); }
    }
    static boolean validBiome(int id) { return id >= 0 && id < PROPERTIES.biomeCount(); }

    /** A live edit failed after the callback succeeded. The owner must stop and reconcile storage. */
    public static final class CommitFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        CommitFailure(String message, Throwable cause) { super(message, cause); }
    }

    record MailChunk(long world,long region,long handle,CalciteV1ChunkView.Location location,
                     TicketedStockLevel level,long order) {}
    boolean currentMailChunk(MailChunk receipt){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign world owner");
        if(chunkRecords==null)return false;
        var w=worlds.apply(receipt.world());
        return w!=null&&w.level()==receipt.level()
                &&w.level().fullResidencyOrder(receipt.location().position())==receipt.order()
                &&receipt.location().equals(chunkRecords.resolve(receipt.world(),w.level(),receipt.handle()));
    }

    /** Only the trusted single-owner region binding may lend access. */
    final class Region {
        private final long world,region;
        private final List<Write> writes = new ArrayList<>();
        private final Map<BlockPos, Integer> proposed = new HashMap<>();
        private int charged, liveChanges;
        private Region(long world,long region) { this.world = world;this.region=region; }
        private record Write(BlockPos pos, int state, int flags) {}
        private World world(long raw) {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign world owner");
            return raw == world ? worlds.apply(raw) : null;
        }
        private int check(long raw) {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign world owner");
            if (worlds.apply(raw) == null) return STALE;
            return raw == world ? 0 : OUT_OF_REGION;
        }
        boolean bindsChunks() { return chunkRecords != null; }

        long chunkAt(long raw, ChunkPos pos) {
            if (!bindsChunks()) return UNSUPPORTED;
            int status = check(raw);
            if (status < 0) return status;
            return chunkRecords.issue(raw,world(raw).level(),pos);
        }

        CalciteV1ChunkView.Location chunkOwner(long handle) {
            var w = world(world);
            if (!bindsChunks() || w == null) return null;
            return chunkRecords.resolve(world,w.level(),handle);
        }

        boolean mailWorld(CalciteV1ChunkView.Location at){return bindsChunks()&&chunkRecords.inWorld(world,at);}

        /** Stable chunk_at handles only; temporary event views cannot outlive their callback. */
        MailChunk mailChunk(long handle){
            if(!bindsChunks()||new CalciteV1.Handle(handle).generation()!=1)return null;
            var w=world(world);
            if(w==null)return null;
            var at=chunkRecords.resolve(world,w.level(),handle);
            if(at==null)return null;
            long order=w.level().fullResidencyOrder(at.position());
            return order==0?null:new MailChunk(world,region,handle,at,w.level(),order);
        }

        CalciteV1Core.ScratchSequence scratchSequence() { return chunkRecords.scratch; }
        CalciteV1ChunkView.Location chunkLocation(CalciteV1.Handle handle) { return chunkRecords.location(handle); }

        Read chunkNbt(CalciteV1ChunkView.Location location) {
            var w = world(world);
            if (w == null) return Read.fail(NOT_FOUND);
            if (!chunkRecords.inWorld(world,location)) return Read.fail(OUT_OF_REGION);
            var doc = chunkRecords.snapshot(location,w.level());
            if (doc == null) return Read.fail(NOT_FOUND);
            try { return Read.ok(doc.bytes()); }
            catch (IOException unavailable) { return Read.fail(NOT_FOUND); }
        }

        private LoadedChunk chunk(World w, int x, int z) throws IOException {
            return w.level().editable(new ChunkPos(x, z)).orElse(null);
        }

        /**
         * Stage a whole box or nothing. The wire order is Y, Z, X. The live editor currently
         * supports ordinary blocks and the neighbor/client flags only.
         */
        int write(long raw, int x0, int y0, int z0, int x1, int y1, int z1, int[] states, int flags) {
            long dx = (long)x1 - x0 + 1, dy = (long)y1 - y0 + 1, dz = (long)z1 - z0 + 1;
            if (dx < 1 || dy < 1 || dz < 1 || dx > 4096 || dy > 4096 || dz > 4096
                    || dx * dy * dz > 4096 || dx * dy * dz != states.length || (flags & ~0x3ff) != 0)
                return BAD_ARGUMENT;
            int status = check(raw);
            if (status < 0) return status;
            var w = world(raw);
            if (w.live() == null || (flags & ~3) != 0) return UNSUPPORTED;
            if (y0 < w.minY() || y1 >= w.maxY()) return BAD_ARGUMENT;
            if (states.length > MAX_WRITES - charged) return BUDGET;
            for (int state : states) if (state < 0 || state >= PROPERTIES.stateCount()) return BAD_ARGUMENT;
            var staged = new ArrayList<Write>(states.length);
            var chunks = new HashMap<ChunkPos, LoadedChunk>();
            var neighborhoods = new java.util.HashSet<ChunkPos>();
            int newChanges = 0;
            try {
                int i = 0;
                for (long y = y0; y <= y1; y++) for (long z = z0; z <= z1; z++) for (long x = x0; x <= x1; x++) {
                    var pos = new BlockPos((int)x, (int)y, (int)z);
                    int state = states[i++];
                    var at = new ChunkPos(pos.x() >> 4, pos.z() >> 4);
                    var c = chunks.get(at);
                    if (c == null) {
                        c = chunk(w, at.x(), at.z());
                        if (c == null) return NOT_FOUND;
                        chunks.put(at, c);
                    }
                    var diskPos = new calcite.world.BlockPos(pos.x(), pos.y(), pos.z());
                    if (!LiveChunkEditor.canReplace(c, diskPos, state)) return UNSUPPORTED;
                    // The live lighting editor requires a held 3x3 neighborhood.
                    int current = proposed.getOrDefault(pos, c.world().block(pos.x() & 15, pos.y(), pos.z() & 15));
                    if (current != state && neighborhoods.add(at)) {
                        for (int cx = at.x() - 1; cx <= at.x() + 1; cx++)
                            for (int cz = at.z() - 1; cz <= at.z() + 1; cz++)
                                if (chunk(w, cx, cz) == null) return NOT_FOUND;
                    }
                    if (current != state) newChanges++;
                    staged.add(new Write(pos, state, flags));
                }
            } catch (IOException e) { return IO_ERROR; }
            if (newChanges > MAX_LIVE_CHANGES - liveChanges) return BUDGET;
            writes.addAll(staged);
            for (var write : staged) proposed.put(write.pos(), write.state());
            charged += states.length;
            liveChanges += newChanges;
            return 0;
        }

        /** Commit only after the guest returns successfully. Persistence failures stop the owner. */
        void finish(boolean success) {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign world owner");
            if (!success || writes.isEmpty()) return;
            var w = world(world);
            if (w == null || w.live() == null) throw new CommitFailure("world retired before block commit", null);
            try {
                for (var write : writes) {
                    var before = w.live().state(write.pos());
                    if (before.isPresent() && before.getAsInt() == write.state()) continue;
                    if (w.live().replace(write.pos(), write.state(), write.flags()).isEmpty())
                        throw new CommitFailure("staged block could not be applied", null);
                }
            } catch (CommitFailure failure) { throw failure; }
            catch (IOException | RuntimeException failure) { throw new CommitFailure("block persistence failed", failure); }
            finally { writes.clear(); }
        }
        Read top(long raw, int x, int z, int height) {
            if (height < 0 || height >= HEIGHTS.length) return Read.fail(BAD_ARGUMENT);
            int status = check(raw);
            if (status < 0) return Read.fail(status);
            if (height == 0 || height == 2) return Read.fail(BAD_ARGUMENT);
            var w = world(raw);
            try {
                var c = chunk(w, x >> 4, z >> 4);
                if (c == null) return Read.fail(NOT_FOUND);
                int y = c.world().height(HEIGHTS[height], x & 15, z & 15);
                return Read.ok(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(y).array());
            } catch (IOException e) { return Read.fail(IO_ERROR); }
        }
        Read block(long raw, int x, int y, int z) {
            int status = check(raw);
            if (status < 0) return Read.fail(status);
            var w = world(raw);
            if (y < w.minY() || y >= w.maxY()) return word(VOID_AIR);
            try {
                var c = chunk(w, x >> 4, z >> 4);
                return c == null ? Read.fail(NOT_FOUND) : word(c.world().block(x & 15, y, z & 15));
            } catch (IOException e) { return Read.fail(IO_ERROR); }
        }
        Read blockEntity(long raw, int x, int y, int z) {
            int status = check(raw);
            if (status < 0) return Read.fail(status);
            var w = world(raw);
            if (y < w.minY() || y >= w.maxY()) return Read.fail(BAD_ARGUMENT);
            LoadedChunk c;
            try { c = chunk(w, x >> 4, z >> 4); }
            catch (IOException failed) { return Read.fail(IO_ERROR); }
            if (c == null || !c.entityPositions().contains(new calcite.world.BlockPos(x,y,z)))
                return Read.fail(NOT_FOUND);
            if (c.originalDocument() == null) return Read.fail(UNSUPPORTED);
            if (!(c.originalDocument().tag().children().get("block_entities") instanceof ListTag entities))
                return Read.fail(UNSUPPORTED);

            // The last saved record at a position wins. Never use the smaller client projection.
            for (int i = entities.elements().size() - 1; i >= 0; i--) {
                if (!(entities.elements().get(i) instanceof CompoundTag tag)) continue;
                var fields = tag.children();
                if (!new IntTag(x).equals(fields.get("x")) || !new IntTag(y).equals(fields.get("y"))
                        || !new IntTag(z).equals(fields.get("z"))) continue;
                if (!(fields.get("id") instanceof StringTag kind)) return Read.fail(UNSUPPORTED);
                String state = VanillaWorldRegistries.v26_4_1().commandText(c.world().block(x & 15,y,z & 15));
                int properties = state.indexOf('[');
                if (!kind.value().equals(properties < 0 ? state : state.substring(0,properties)))
                    return Read.fail(UNSUPPORTED);
                if (fields.containsKey("keepPacked") && !new ByteTag((byte)0).equals(fields.get("keepPacked")))
                    return Read.fail(UNSUPPORTED);
                if (fields.containsKey("components") && !(fields.get("components") instanceof CompoundTag comp
                        && comp.children().isEmpty())) return Read.fail(UNSUPPORTED);

                var saved = new HashMap<String,Tag>();
                switch (kind.value()) {
                    case "minecraft:bell", "minecraft:daylight_detector", "minecraft:end_portal",
                            "minecraft:ender_chest" -> { }
                    case "minecraft:comparator", "minecraft:potent_sulfur" -> {
                        boolean comparator = kind.value().equals("minecraft:comparator");
                        String name = comparator ? "OutputSignal" : "countdown";
                        Tag value = fields.getOrDefault(name, new IntTag(comparator ? 0 : -1));
                        if (!(value instanceof IntTag)) return Read.fail(UNSUPPORTED);
                        saved.put(name, value);
                    }
                    default -> { return Read.fail(UNSUPPORTED); }
                }
                // Calx block_data_order: metadata is inserted last; keepPacked is storage-only.
                saved.put("components",new CompoundTag(Map.of()));
                for (String key : List.of("id","x","y","z")) saved.put(key,fields.get(key));
                try { return Read.ok(NbtCodec.writeNetwork(new CompoundTag(saved))); }
                catch (IOException malformed) { return Read.fail(INTERNAL); }
            }
            return Read.fail(NOT_FOUND);
        }
        Read box(long raw, int x0, int y0, int z0, int x1, int y1, int z1) {
            long dx = (long)x1 - x0 + 1, dy = (long)y1 - y0 + 1, dz = (long)z1 - z0 + 1;
            if (dx < 1 || dy < 1 || dz < 1 || dx > 4096 || dy > 4096 || dz > 4096 || dx * dy * dz > 4096)
                return Read.fail(BAD_ARGUMENT);
            int status = check(raw);
            if (status < 0) return Read.fail(status);
            var w = world(raw);
            var chunks = new HashMap<ChunkPos, LoadedChunk>();
            var out = ByteBuffer.allocate((int)(dx * dy * dz * 4)).order(ByteOrder.LITTLE_ENDIAN);
            try {
                for (long y = y0; y <= y1; y++) for (long z = z0; z <= z1; z++) for (long x = x0; x <= x1; x++) {
                    if (y < w.minY() || y >= w.maxY()) { out.putInt(VOID_AIR); continue; }
                    var at = new ChunkPos((int)x >> 4, (int)z >> 4);
                    var c = chunks.get(at);
                    if (c == null) {
                        c = chunk(w, at.x(), at.z());
                        if (c == null) return Read.fail(NOT_FOUND);
                        chunks.put(at, c);
                    }
                    out.putInt(c.world().block((int)x & 15, (int)y, (int)z & 15));
                }
                return Read.ok(out.array());
            } catch (IOException e) { return Read.fail(IO_ERROR); }
        }
        Read section(long raw, int cx, int sy, int cz) {
            if (cx < (Integer.MIN_VALUE >> 4) || cx > (Integer.MAX_VALUE >> 4)
                    || sy < (Integer.MIN_VALUE >> 4) || sy > (Integer.MAX_VALUE >> 4)
                    || cz < (Integer.MIN_VALUE >> 4) || cz > (Integer.MAX_VALUE >> 4)) return Read.fail(BAD_ARGUMENT);
            int status = check(raw);
            if (status < 0) return Read.fail(status);
            var w = world(raw);
            int base = sy << 4;
            if (base < w.minY() || base >= w.maxY()) return Read.fail(BAD_ARGUMENT);
            try {
                var c = chunk(w, cx, cz);
                if (c == null) return Read.fail(NOT_FOUND);
                var out = ByteBuffer.allocate(16648).order(ByteOrder.LITTLE_ENDIAN);
                int nonAir = 0;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    int state = c.world().block(x, base + y, z);
                    out.putInt(state);
                    if (!PROPERTIES.air(state)) nonAir++;
                }
                for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++)
                    out.putInt(c.world().biome(x * 4, base + y * 4, z * 4));
                out.putInt(nonAir).putInt(0);
                return Read.ok(out.array());
            } catch (IOException e) { return Read.fail(IO_ERROR); }
        }
    }

    Region bind(CalciteV1AdmissionView admission) {
        if (Thread.currentThread() != owner) throw new IllegalStateException("foreign world owner");
        var region = admission == null ? null : admission.region();
        return region == null || !region.singleOwner() ? null : new Region(region.world(),region.id());
    }
    private static Read word(int value) {
        return Read.ok(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array());
    }
}
