package calcite.world;

import calcite.world.LightSectionTopology.Section;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Combines native-order block-light queues with dynamic section data and publishable layers.
 * This executes only block light. The region owner serializes updates and supplies block states.
 * There is deliberately no server, storage-file, or listener setup in this class.
 */
public final class PersistentBlockLight {
    public record Run(int drainedEntries, BlockLightLayerStore.Publication publication) {}
    private final BlockLightLayerStore store = new BlockLightLayerStore();
    private final FixedBlockLight engine;
    private final LightStates states;

    public PersistentBlockLight(LightStates states, FixedBlockLight.StateSource blocks) {
        Objects.requireNonNull(blocks, "block states");
        this.states = Objects.requireNonNull(states, "light states");
        engine = new FixedBlockLight(states, blocks, new FixedBlockLight.Backing() {
            public boolean stores(BlockPos pos) { return store.stores(pos); }
            public int level(BlockPos pos) { return store.storedLevel(pos); }
            public void level(BlockPos pos, int value) { store.setStoredLevel(pos, value); }
        });
    }

    public void updateSectionStatus(Section section, boolean empty) { store.updateSectionStatus(section, empty); }
    void updateSectionStatus(Section section,boolean empty,boolean leaving){store.updateSectionStatus(section,empty,leaving);}
    void setGoesOn(boolean enabled){store.setGoesOn(enabled);}
    void setHere(ChunkPos chunk,boolean present){store.setHere(chunk,present);}
    Optional<NibbleLayer> dataForSave(Section section){return store.dataForSave(section);}
    public void queueSectionData(Section section, NibbleLayer data) { store.queueSectionData(section, data); }
    public void retainData(ChunkPos chunk, boolean retain) { store.retainData(chunk, retain); }
    public void setLightEnabled(ChunkPos chunk, boolean enabled) { engine.setLightEnabled(chunk, enabled); }
    public void checkBlock(BlockPos position) { engine.checkBlock(position); }
    public boolean lightEnabled(ChunkPos column) { return engine.lightEnabled(column); }

    /**
     * Applies a block change to the supplied owner chunk then enqueues the original topology and
     * block-physics checks. The state accessor must point to the same mutable chunk.
     */
    public int editBlock(WorldChunk chunk, BlockPos position, int newState) {
        int sectionIndex = (position.y() - chunk.minY()) >> 4;
        boolean wasEmpty = chunk.counts(sectionIndex).nonEmpty() == 0;
        int old = chunk.setBlock(position.x() & 15, position.y(), position.z() & 15, newState);
        if (old < 0) return -1;
        boolean empty = chunk.counts(sectionIndex).nonEmpty() == 0;
        if (wasEmpty != empty) updateSectionStatus(new Section(position.x() >> 4, position.y() >> 4, position.z() >> 4), empty);
        if (LightStateChanges.differ(states, old, newState)) checkBlock(position);
        return old;
    }

    /** Caller provides block sources in original y/z/x source order. */
    public void propagateLightSources(ChunkPos chunk, Iterable<BlockPos> sources) { engine.propagateLightSources(chunk,sources); }

    /** Counts/tells the currently occupied block sections during chunk initialization. */
    public void initializeChunkSections(ChunkPos position, WorldChunk data) {
        for (int section = 0; section < data.sectionCount(); section++) {
            if (data.counts(section).nonEmpty() != 0)
                updateSectionStatus(new Section(position.x(), (data.minY() >> 4) + section, position.z()), false);
        }
    }

    /** Collects emitters, or just enables the column if its chunk is not loaded. */
    public void propagateChunk(ChunkPos pos, WorldChunk chunk) {
        if (chunk == null) {
            setLightEnabled(pos, true);
            return;
        }
        var sources = new ArrayList<BlockPos>();
        for (int section = 0; section < chunk.sectionCount(); section++) {
            if (chunk.counts(section).nonEmpty() == 0) continue;
            int base = chunk.minY() + section * 16;
            for (int y = base; y < base + 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                if (states.emission(chunk.block(x,y,z)) > 0)
                    sources.add(new BlockPos((pos.x() << 4) + x, y, (pos.z() << 4) + z));
            }
        }
        propagateLightSources(pos, sources);
    }

    public boolean hasLightWork() { return engine.hasLightWork() || store.hasPendingPublication(); }
    public int lightValue(BlockPos position) { return store.visibleLevel(position); }
    boolean visibleHorizontalRows(ChunkPos at,int first,int sections,byte[] rows){return store.visibleHorizontalRows(at,first,sections,rows);}
    public Optional<NibbleLayer> dataForPacket(Section section) { return store.dataForPacket(section); }
    public Optional<NibbleLayer> visibleLayer(Section section) { return store.visibleLayer(section); }
    public Set<Section> visibleSections() { return store.visibleSections(); }

    /** As vanilla: both queues drain before removing layers and publishing saved/new data. */
    public Run runLightUpdates() { return new Run(engine.runUpdates(), store.publish()); }
}
