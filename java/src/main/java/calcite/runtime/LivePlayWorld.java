package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.world.ChunkPos;
import calcite.world.ChunkPacket;
import calcite.world.FreshStockLighting;
import calcite.world.LiveChunkEditor;
import calcite.world.SavedChunkFeed.LoadedChunk;
import calcite.world.SavedChunkTicks;
import java.io.IOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owner-thread block changes shared by Play sessions and scheduled work in one dimension. */
public final class LivePlayWorld {
    private final Thread owner = Thread.currentThread();
    private final TicketedStockLevel level;
    private final boolean sky;
    private final Consumer<LiveChunkEditor.Edit> changed;
    private final LinkedHashMap<ChunkPos, FreshStockLighting.Full> pending = new LinkedHashMap<>();
    private record Publication(LiveChunkEditor.Edit edit, int flags) {}
    private final ArrayDeque<Publication> publications = new ArrayDeque<>();
    private int updateFlags = 3;
    private long order;
    private TicketedStockSimulation simulation;
    private Supplier<TicketedStockSimulation> simulationSource;

    public LivePlayWorld(TicketedStockLevel level, boolean sky, Consumer<LiveChunkEditor.Edit> changed) {
        this.level = Objects.requireNonNull(level);
        this.sky = sky;
        this.changed = Objects.requireNonNull(changed);
    }
    public LivePlayWorld(TicketedStockWorld dimension, boolean sky, Consumer<LiveChunkEditor.Edit> changed) {
        this(dimension.level(), sky, changed);
        simulationSource = dimension::simulation;
    }
    /** Bind once after the dimension's simulation has been constructed. */
    public void bind(TicketedStockSimulation simulation) {
        check();
        if (this.simulation != null) throw new IllegalStateException("simulation already bound");
        this.simulation = Objects.requireNonNull(simulation);
    }
    private TicketedStockSimulation simulation() {
        return simulation != null ? simulation : Objects.requireNonNull(simulationSource, "simulation is not bound").get();
    }
    public OptionalInt state(BlockPos pos) { check(); return level.block(pos); }
    /** Verify a trusted plugin binding refers to this live level. */
    public boolean owns(TicketedStockLevel candidate) { check(); return level == candidate; }
    private static calcite.world.BlockPos position(BlockPos pos) {
        return new calcite.world.BlockPos(pos.x(), pos.y(), pos.z());
    }
    /** Apply and persist an ordinary block edit, publishing only after the affected columns save. */
    public Optional<LiveChunkEditor.Edit> replace(BlockPos pos, int state) throws IOException {
        return replace(pos, state, 3);
    }
    /** The two low bits control neighbor notifications and client publication. */
    public Optional<LiveChunkEditor.Edit> replace(BlockPos pos, int state, int flags) throws IOException {
        check();
        if ((flags & ~3) != 0) throw new IllegalArgumentException("unsupported block update flags");
        flush();
        var center = new ChunkPos(pos.x() >> 4, pos.z() >> 4);
        var neighborhood = new LinkedHashMap<ChunkPos, LoadedChunk>();
        for (int x = center.x() - 1; x <= center.x() + 1; x++) for (int z = center.z() - 1; z <= center.z() + 1; z++) {
            var at = new ChunkPos(x, z);
            var loaded = level.editable(at);
            if (loaded.isEmpty()) return Optional.empty();
            neighborhood.put(at, loaded.orElseThrow());
        }
        var edit = LiveChunkEditor.replace(neighborhood, position(pos), state, sky);
        if (edit.isEmpty()) return Optional.empty();
        for (var delta : edit.orElseThrow().changes()) {
            var before = level.full(delta.position()).orElseThrow(() -> new IOException("edited column lost its ticket"));
            pending.put(delta.position(), new FreshStockLighting.Full(delta.packet(), before.ticks(), delta.document()));
        }
        publications.addLast(new Publication(edit.orElseThrow(), flags));
        flush();
        return edit;
    }
    /** Retry outstanding writes before releasing the owner. Failed entries remain pending. */
    public void flush() throws IOException {
        check();
        for (var entry : List.copyOf(pending.entrySet())) {
            level.save(entry.getKey(), entry.getValue());
            pending.remove(entry.getKey());
        }
        // Remove before calling out because neighbor updates may themselves edit the world.
        while (!publications.isEmpty()) {
            var publication = publications.removeFirst();
            int previous = updateFlags;
            updateFlags = publication.flags();
            try { changed.accept(publication.edit()); }
            finally { updateFlags = previous; }
        }
    }
    /** Flags for the publication currently being delivered to the live simulation hooks. */
    public int updateFlags() { check(); return updateFlags; }
    public void scheduleBlock(int kind, BlockPos pos, int delay, int priority) {
        check();
        var ticks = simulation();
        ticks.scheduleBlock(new Tick(kind, pos, ticks.gameTime() + Math.max(0, delay), priority, order++));
    }
    public void scheduleFluid(int kind, BlockPos pos, int delay, int priority) {
        check();
        var ticks = simulation();
        ticks.scheduleFluid(new Tick(kind, pos, ticks.gameTime() + Math.max(0, delay), priority, order++));
    }
    /** Persist the actual pending queues with the latest edited document before ticket release. */
    public void saveTicks(calcite.game.BlockPos.ChunkPos chunk, SavedChunkTicks.Queues queues,
                          long gameTime, SavedChunkTicks codec) throws IOException {
        check();
        flush();
        var at = new ChunkPos(chunk.x(), chunk.z());
        var before = level.full(at).orElseThrow(() -> new IOException("tick column is no longer held"));
        var document = Objects.requireNonNull(before.document(), "stock document");
        var fields = new LinkedHashMap<>(document.tag().children());
        fields.putAll(codec.pack(gameTime, queues).children());
        var updated = document.withTag(new calcite.wire.NbtCodec.CompoundTag(fields));
        level.save(at, new FreshStockLighting.Full(before.packet(), queues, updated));
    }
    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("live world belongs to its tick owner");
    }
}
