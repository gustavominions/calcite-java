package calcite.world;

import calcite.world.LightSectionTopology.Section;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Direct storage semantics for 26.4.1 sky light. This is storage, not propagation:
 * an owning engine is responsible for computing and writing each now-affected level.
 */
public final class SkyLightLayerStore {
    private record Visible(int lowest, Map<ChunkPos, Integer> tops, Map<Section, NibbleLayer> layers) {}
    private final Map<ChunkPos, Integer> tops = new HashMap<>();
    private final Set<ChunkPos> enabled = new HashSet<>();
    private int lowest = Integer.MAX_VALUE;
    private volatile Visible visible = new Visible(lowest, Map.of(), Map.of());
    private final BlockLightLayerStore layers = new BlockLightLayerStore(new BlockLightLayerStore.LayerRules() {
        @Override public NibbleLayer create(Section section) {
            if (!aboveData(section)) {
                Section above = section.offset(0, 1, 0);
                while (!layers.stores(above)) above = above.offset(0, 1, 0);
                return layers.borrowedUpdatingLayer(above).repeatFirst();
            }
            return new NibbleLayer(lightEnabled(column(section)) ? 15 : 0);
        }

        @Override public void added(Section section) {
            lowest = Math.min(lowest, section.y());
            ChunkPos chunk = column(section);
            int next = section.y() + 1;
            if (next > topSectionY(chunk)) tops.put(chunk, next);
        }

        @Override public void removed(Section section) {
            ChunkPos chunk = column(section);
            if (topSectionY(chunk) != section.y() + 1) return;
            int y = section.y() - 1;
            Section below = section.offset(0, -1, 0);
            while (y >= lowest && !layers.stores(below)) {
                y--;
                below = below.offset(0, -1, 0);
            }
            if (layers.stores(below)) tops.put(chunk, y + 1);
            else tops.remove(chunk);
        }

        @Override public void published(Map<Section, NibbleLayer> snapshot) {
            visible = new Visible(lowest, Map.copyOf(tops), snapshot);
        }
    });

    public void setLightEnabled(ChunkPos chunk, boolean on) {
        if (on) enabled.add(chunk);
        else enabled.remove(chunk);
    }

    public boolean lightEnabled(ChunkPos chunk) { return enabled.contains(chunk); }

    /** Lowest section ever allocated; does not rise as columns unload. */
    public int bottomSectionY() { return lowest; }
    /** Exclusive ceiling of stored sections, or the historical bottom if there is no data. */
    public int topSectionY(ChunkPos chunk) { return tops.getOrDefault(chunk, lowest); }
    public boolean hasDataAtOrBelow(int sectionY) { return sectionY >= lowest; }
    public boolean aboveData(Section section) {
        int top = topSectionY(column(section));
        return top == lowest || section.y() >= top;
    }

    public void updateSectionStatus(Section section, boolean empty) { layers.updateSectionStatus(section, empty); }
    void updateSectionStatus(Section section,boolean empty,boolean leaving){layers.updateSectionStatus(section,empty,leaving);}
    void setGoesOn(boolean enabled){layers.setGoesOn(enabled);}
    void setHere(ChunkPos chunk,boolean present){layers.setHere(chunk,present);}
    Optional<NibbleLayer> dataForSave(Section section){return layers.dataForSave(section);}
    boolean hasSaveOnly(){return layers.hasSaveOnly();}
    void dropChangedSaveOnly(Set<ChunkPos> checked){layers.dropChangedSaveOnly(checked);}
    public void queueSectionData(Section section, NibbleLayer data) { layers.queueSectionData(section, data); }
    public void retainData(ChunkPos chunk, boolean retain) { layers.retainData(chunk, retain); }
    public void setStoredLevel(BlockPos pos, int level) { layers.setStoredLevel(pos, level); }
    public boolean stores(Section section) { return layers.stores(section); }
    public Optional<NibbleLayer> updatingLayer(Section section) { return layers.updatingLayer(section); }
    public Optional<NibbleLayer> visibleLayer(Section section) { return layers.visibleLayer(section); }
    public Optional<NibbleLayer> dataForPacket(Section section) { return layers.dataForPacket(section); }
    public Optional<NibbleLayer> queuedLayer(Section section) { return layers.queuedLayer(section); }
    public Set<Section> updatingSections() { return layers.updatingSections(); }
    public Set<Section> visibleSections() { return layers.visibleSections(); }
    public Set<Section> queuedSections() { return layers.queuedSections(); }
    public boolean hasInconsistencies() { return layers.hasInconsistencies(); }
    boolean hasPendingPublication() { return layers.hasPendingPublication(); }
    public BlockLightLayerStore.Publication publish() { return layers.publish(); }

    // Used by the owning propagation service, which performs bulk source initialization
    // without emitting the adjacent-block callback footprint of individual voxel writes.
    NibbleLayer borrowedUpdatingLayerForWrite(Section section) { return layers.borrowedUpdatingLayerForWrite(section); }
    void fillStoredLayer(Section section, int level) { layers.fillStoredLayer(section, level); }
    void fillEmptyLayer(Section section, int level) { layers.fillEmptyLayer(section, level); }
    int storedLevel(BlockPos pos) { return layers.storedLevel(pos); }

    public int updatingLevel(BlockPos input) {
        BlockPos pos = BlockPos.unpack(input.pack());
        Section section = section(pos);
        int top = topSectionY(column(section));
        if (top == lowest || section.y() >= top) return lightEnabled(column(section)) ? 15 : 0;
        NibbleLayer direct = layers.borrowedUpdatingLayer(section);
        if (direct != null) return direct.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
        for (int y = section.y() + 1; y < top; y++) {
            var inherited = layers.borrowedUpdatingLayer(new Section(section.x(), y, section.z()));
            if (inherited != null) return inherited.get(pos.x() & 15, 0, pos.z() & 15);
        }
        return 15;
    }

    public int visibleLevel(BlockPos input) {
        BlockPos pos = BlockPos.unpack(input.pack());
        Section section = section(pos);
        Visible seen = visible;
        int top = seen.tops.getOrDefault(column(section), seen.lowest);
        if (top == seen.lowest || section.y() >= top) return 15;
        NibbleLayer direct = seen.layers.get(section);
        if (direct != null) return direct.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
        for (int y = section.y() + 1; y < top; y++) {
            var inherited = seen.layers.get(new Section(section.x(), y, section.z()));
            if (inherited != null) return inherited.get(pos.x() & 15, 0, pos.z() & 15);
        }
        return 15;
    }

    /** Same visible inheritance as visibleLevel, including absent sky
     * sections which repeat the bottom row of the first layer above. */
    boolean visibleHorizontalRows(ChunkPos column,int firstSection,int sections,byte[] rows){
        Visible seen=visible;
        int top=seen.tops.getOrDefault(column,seen.lowest);
        byte[] inherited=null;
        for(int i=0;i<sections;i++){
            int sy=firstSection+i,offset=i<<4;
            if(top==seen.lowest||sy>=top){
                java.util.Arrays.fill(rows,offset,offset+16,(byte)15);continue;
            }
            var direct=seen.layers.get(new Section(column.x(),sy,column.z()));
            if(direct!=null){
                if(!direct.copyHorizontalRows(rows,offset))return false;
                continue;
            }
            byte value=15;
            for(int y=sy+1;y<top;y++){
                var above=seen.layers.get(new Section(column.x(),y,column.z()));
                if(above==null)continue;
                if(inherited==null)inherited=new byte[16];
                if(!above.copyHorizontalRows(inherited,0))return false;
                value=inherited[0];break;
            }
            java.util.Arrays.fill(rows,offset,offset+16,value);
        }
        return true;
    }

    private static ChunkPos column(Section section) { return new ChunkPos(section.x(), section.z()); }
    static Section section(BlockPos pos) { return new Section(pos.x() >> 4, pos.y() >> 4, pos.z() >> 4); }
}
