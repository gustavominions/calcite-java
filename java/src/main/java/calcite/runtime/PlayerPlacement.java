package calcite.runtime;

import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayJoinPackets.GameMode;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

import static calcite.runtime.SavedPlayerPosition.Position;
import static calcite.runtime.SavedPlayerPosition.Rotation;
import static calcite.runtime.SavedPlayerPosition.number;

/**
 * Coordinator-owned PrepareSpawnTask and the state portion of Ready.spawn. It never touches the
 * socket, creates a level, or invents a spawn for missing terrain. The wire layer sends
 * FinishConfiguration only after tick() returns READY and commits only after the client acks.
 */
public final class PlayerPlacement {
    public static final int SPAWN_RADIUS = 3, MOST_CANDIDATES = 1024, FULL_LEVEL = 33;
    public enum State { WAIT_WORLD_SPAWN, SEARCH, WAIT_CHUNKS, READY, COMMITTED, CANCELLED }
    public record Spawn(String dimension, BlockPos origin, Rotation rotation) {
        public Spawn {
            dimension = SavedPlayerPosition.dimensionId(dimension); Objects.requireNonNull(origin); Objects.requireNonNull(rotation);
        }
    }
    public record Settings(GameMode defaultMode, boolean forceMode, int respawnRadius) {
        public Settings { Objects.requireNonNull(defaultMode); }
    }
    /** A candidate column or the fallback origin; game collision geometry comes from the level. */
    public record Candidate(int x, int z, boolean fallback) {
        ChunkPos chunk() { return new ChunkPos(x >> 4, z >> 4); }
    }
    /** Each method is called on the same world coordinator. */
    public interface LevelAccess {
        List<String> dimensions();
        Spawn worldSpawn();
        boolean worldSpawnPending();
        double distanceToBorder(String dim, int x, int z);
        void requestSearchChunk(String dim, ChunkPos chunk);
        boolean full(String dim, ChunkPos chunk);
        void touchSearchChunk(String dim, ChunkPos chunk);
        /** Upstream respawn_pos and then fits; empty if the candidate cannot be used. */
        OptionalInt safeColumnY(String dim, int x, int z);
        /** Upstream fixup_height with the level's collision blocks, liquids and entities. */
        int fixupHeight(String dim, BlockPos origin);
        /** Add radius-3 PLAYER_SPAWN ticket, request spawn light and dispatch load work. */
        void requestSpawnArea(String dim, ChunkPos center, int radius);
        int loadingLevel(String dim, ChunkPos chunk);
        /** Refresh entity visibility/ingest pending loads for FULL chunks in this square. */
        void updateEntities(String dim, ChunkPos center, int radius);
        boolean entitiesLoaded(String dim, ChunkPos chunk);
        /** As in Ready.keepAlive, called on every ready configuration tick until ack/disconnect. */
        void keepSpawnArea(String dim, ChunkPos center, int radius);
    }
    @FunctionalInterface public interface SavedData {
        /** Null means absent. Throws if reading/upgrading failed; first read fails closed. */
        CompoundTag load(UUID player) throws IOException;
    }

    public record Join(UUID player, int entityId, String dimension, Position position, Rotation rotation,
                       GameMode mode, Optional<GameMode> previousMode, int selectedSlot,
                       PlayJoinPackets.Abilities abilities, boolean mayBuild, CompoundTag savedData,
                       WorldgenRandom.Legacy.State constructorRandom) {
        // Existing detached presentation/identity-check inputs have no
        // constructor receipt and must not invent a private seed.
        public Join(UUID player,int entityId,String dimension,Position position,Rotation rotation,
                    GameMode mode,Optional<GameMode> previousMode,int selectedSlot,
                    PlayJoinPackets.Abilities abilities,boolean mayBuild,CompoundTag savedData){
            this(player,entityId,dimension,position,rotation,mode,previousMode,selectedSlot,abilities,mayBuild,savedData,null);
        }
        public ChunkPos chunk() { return ChunkPos.containing(position.x(), position.z()); }
    }

    public static int searchRadius(int configured, double distanceToBorder) {
        int border = (int)Math.floor(distanceToBorder);
        return border <= 1 ? 1 : Math.min(Math.max(0, configured), border);
    }
    public static int candidateCount(int radius) {
        if (radius < 0) throw new IllegalArgumentException("negative spawn radius");
        long side = (long)radius * 2 + 1;
        return side >= 32 ? MOST_CANDIDATES : (int)(side * side);
    }
    public static final class Walk {
        private final BlockPos origin;
        private final int radius, count, stride, offset;
        private int used;
        public Walk(BlockPos origin, int radius, int offset) {
            this.origin = Objects.requireNonNull(origin); this.radius = radius; count = candidateCount(radius);
            if (offset < 0 || offset >= count) throw new IllegalArgumentException("spawn offset out of range");
            this.offset = offset; stride = count <= 16 ? count - 1 : 17;
        }
        public int count() { return count; }
        public Candidate next() {
            if (used >= count) return new Candidate(origin.x(), origin.z(), true);
            int value = (offset + stride * used++) % count;
            long side = 2L * radius + 1;
            return new Candidate(origin.x() + (int)(value % side) - radius,
                    origin.z() + (int)(value / side) - radius, false);
        }
    }
    private final Thread owner = Thread.currentThread();
    private final UUID player;
    private final Settings settings;
    private final LevelAccess level;
    private final SavedData saves;
    private final LongSupplier nextSeed;
    private final RegionCounters.Seeds entitySeeds;
    private final CompoundTag firstData;
    private final SavedPlayerPosition saved;
    private State state;
    private String dimension;
    private Rotation rotation;
    private Position position;
    private BlockPos origin;
    private Walk walk;
    private Candidate candidate;
    private boolean spawnRequested;
    private Join committed;

    /** Start after configuration's registry tasks. Read errors must disconnect configuration. */
    public static PlayerPlacement begin(UUID authenticatedPlayer, Settings settings, LevelAccess level,
                                        SavedData saves, LongSupplier recordedSpawnSeed) throws IOException {
        return begin(authenticatedPlayer,settings,level,saves,recordedSpawnSeed,new RegionCounters.Seeds(null,0));
    }
    public static PlayerPlacement begin(UUID authenticatedPlayer,Settings settings,LevelAccess level,
            SavedData saves,LongSupplier recordedSpawnSeed,RegionCounters.Seeds entitySeeds)throws IOException{
        return new PlayerPlacement(authenticatedPlayer,settings,level,saves,recordedSpawnSeed,entitySeeds);
    }
    private PlayerPlacement(UUID player, Settings settings, LevelAccess level, SavedData saves,
                            LongSupplier recordedSpawnSeed,RegionCounters.Seeds entitySeeds) throws IOException {
        this.player = Objects.requireNonNull(player); this.settings = Objects.requireNonNull(settings);
        this.level = Objects.requireNonNull(level); this.saves = Objects.requireNonNull(saves);
        nextSeed = Objects.requireNonNull(recordedSpawnSeed);
        this.entitySeeds=Objects.requireNonNull(entitySeeds);
        firstData = saves.load(player);
        saved = SavedPlayerPosition.read(firstData);
        initialize();
    }
    private void owner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("spawn task is coordinator-owned");
    }
    public State state() { owner(); return state; }
    public Optional<String> savedPositionDiagnostic() { owner(); return saved.logged(); }

    private void initialize() {
        Spawn spawn = level.worldSpawn();
        var dims = List.copyOf(level.dimensions());
        if (dims.isEmpty()) throw new IllegalStateException("world has no dimensions");
        String fallback = dims.contains(spawn.dimension) ? spawn.dimension :
                dims.contains("minecraft:overworld") ? "minecraft:overworld" : dims.getFirst();
        dimension = saved.dimension().filter(dims::contains).orElse(fallback);
        rotation = saved.rotation().orElse(spawn.rotation);
        if (saved.position().isPresent()) {
            place(saved.position().orElseThrow());
            return;
        }
        if (level.worldSpawnPending()) { state = State.WAIT_WORLD_SPAWN; return; }
        origin = spawn.origin;
        if (settings.defaultMode == GameMode.SPECTATOR) place(center(origin.x(), origin.y(), origin.z()));
        else if (settings.defaultMode == GameMode.ADVENTURE) place(center(origin.x(), level.fixupHeight(dimension, origin), origin.z()));
        else {
            int radius = searchRadius(settings.respawnRadius, level.distanceToBorder(dimension, origin.x(), origin.z()));
            int offset = new WorldgenRandom.Legacy(nextSeed.getAsLong()).nextInt(candidateCount(radius));
            walk = new Walk(origin, radius, offset);
            state = State.SEARCH;
            nextCandidate();
        }
    }
    private void nextCandidate() {
        candidate = walk.next();
        level.requestSearchChunk(dimension, candidate.chunk());
    }
    private static Position center(int x, int y, int z) { return new Position(x + .5, y, z + .5); }
    private void place(Position where) { position = where; walk = null; candidate = null; state = State.WAIT_CHUNKS; }
    private ChunkPos centerChunk() { return ChunkPos.containing(position.x(), position.z()); }

    /** Tick once on the server/world thread. A ready tick also extends the spawn ticket. */
    public State tick() {
        owner();
        if (state == State.WAIT_WORLD_SPAWN) {
            if (level.worldSpawnPending()) return state;
            initialize();
        }
        while (state == State.SEARCH && level.full(dimension, candidate.chunk())) {
            if (candidate.fallback) { place(center(origin.x(), level.fixupHeight(dimension, origin), origin.z())); break; }
            level.touchSearchChunk(dimension, candidate.chunk());
            var safeY = level.safeColumnY(dimension, candidate.x, candidate.z);
            if (safeY.isPresent()) place(center(candidate.x, safeY.getAsInt(), candidate.z));
            else nextCandidate();
        }
        if (state == State.WAIT_CHUNKS) {
            var c = centerChunk();
            if (!spawnRequested) { spawnRequested = true; level.requestSpawnArea(dimension, c, SPAWN_RADIUS); }
            if (allAround(c, false)) {
                level.updateEntities(dimension, c, SPAWN_RADIUS);
                if (allAround(c, true)) state = State.READY;
            }
        }
        if (state == State.READY) level.keepSpawnArea(dimension, centerChunk(), SPAWN_RADIUS);
        return state;
    }
    private boolean allAround(ChunkPos c, boolean entities) {
        for (int dx = -SPAWN_RADIUS; dx <= SPAWN_RADIUS; dx++)
            for (int dz = -SPAWN_RADIUS; dz <= SPAWN_RADIUS; dz++) {
                var at = new ChunkPos(c.x() + dx, c.z() + dz);
                if (entities) {
                    if (level.full(dimension, at) && !level.entitiesLoaded(dimension, at)) return false;
                } else if (level.loadingLevel(dimension, at) <= FULL_LEVEL && !level.full(dimension, at)) return false;
            }
        return true;
    }
    /** Abort without granting play; spawn tickets follow their existing expiry. */
    public void cancel() {
        owner();
        if (state == State.COMMITTED) throw new IllegalStateException("join already committed");
        state = State.CANCELLED;
    }
    /** Called once after JoinWorld ack. Allocate the entity ID only after nearby entities are loaded. */
    public Join commit(IntSupplier entityIds) { return commit(entityIds, OptionalInt.empty()); }
    /** Hot-restart adoption retains the carried entity ID. */
    public Join commit(IntSupplier entityIds, OptionalInt carriedEntity) {
        return commit(entityIds,carriedEntity,System.nanoTime()/1_000_000L);
    }
    Join commit(IntSupplier entityIds,OptionalInt carriedEntity,long ownerMillis) {
        owner();
        if (state != State.READY) throw new IllegalStateException("spawn is not ready");
        int entityId = carriedEntity.orElseGet(Objects.requireNonNull(entityIds));
        // Consume the ready transition once, even if the load/caller unexpectedly throws.
        state = State.COMMITTED;
        long seed;
        synchronized(entitySeeds){seed=entitySeeds.take(entityId,ownerMillis);}
        var constructor=StockPlayerRandom.construct(seed);
        var turn=new ResidentRotation(constructor.yaw(),0);
        CompoundTag data;
        try { data = saves.load(player); }
        catch (IOException failedSecondRead) { data = firstData; }
        var fields = data == null ? Map.<String,calcite.wire.NbtCodec.Tag>of() : data.children();
        if(data!=null){
            var loaded=Objects.requireNonNullElse(ResidentRotation.read(fields.get("Rotation")),ResidentRotation.ZERO).setOn(turn);
            turn=new ResidentRotation(loaded.yaw()%360f,loaded.pitch());
        }
        turn=new ResidentRotation(rotation.yaw(),rotation.pitch()).setOn(turn);
        GameMode mode = settings.forceMode ? settings.defaultMode : mode(number(fields.get("playerGameType"))).orElse(settings.defaultMode);
        Optional<GameMode> prior = mode(number(fields.get("previousPlayerGameType")));
        var selected = number(fields.get("SelectedItemSlot"));
        int slot = selected == null ? 0 : selected.intValue();
        var abilities = fields.get("abilities") instanceof CompoundTag compound ? compound.children() : Map.<String,calcite.wire.NbtCodec.Tag>of();
        boolean spectator = mode == GameMode.SPECTATOR, creative = mode == GameMode.CREATIVE;
        Number flying = number(abilities.get("flying")), flySpeed = number(abilities.get("flySpeed")), walkSpeed = number(abilities.get("walkSpeed"));
        var sent = new PlayJoinPackets.Abilities(creative || spectator, spectator || creative && flying != null && flying.doubleValue() != 0,
                creative || spectator, creative, flySpeed == null ? .05f : flySpeed.floatValue(), walkSpeed == null ? .1f : walkSpeed.floatValue());
        return committed=new Join(player, entityId, dimension, position, new Rotation(turn.yaw(),turn.pitch()), mode, prior, slot >= 0 && slot < 9 ? slot : 0,
                sent, !spectator && mode != GameMode.ADVENTURE, data,constructor.state());
    }
    /** The saved-world owner can bind a realm ticket only to this placement's actual ACK commit. */
    public boolean committed(Join joined){owner();return committed!=null&&committed==joined;}

    private static Optional<GameMode> mode(Number id) {
        if (id == null || id.intValue()<0 || id.intValue()>3) return Optional.empty();
        return Optional.of(switch(id.intValue()) {
            case 1 -> GameMode.CREATIVE; case 2 -> GameMode.ADVENTURE; case 3 -> GameMode.SPECTATOR; default -> GameMode.SURVIVAL;
        });
    }
}
