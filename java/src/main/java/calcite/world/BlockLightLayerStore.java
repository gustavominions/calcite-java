package calcite.world;

import calcite.world.LightSectionTopology.Section;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 26.4.1 block-light saved layers around the section-topology publication boundary.
 * Operate on the owner thread. This does not run block propagation, update corner skylight,
 * notify external viewers on its own, or load any files.
 */
public final class BlockLightLayerStore {
    public record Publication(Set<Section> removed, Set<Section> changed,
                              Set<Section> notificationTargets, Set<Section> visible) {
        public Publication {
            removed = Set.copyOf(removed);
            changed = Set.copyOf(changed);
            notificationTargets = Set.copyOf(notificationTargets);
            visible = Set.copyOf(visible);
        }
    }

    interface LayerRules {
        NibbleLayer create(Section section);
        void added(Section section);
        void removed(Section section);
        void published(Map<Section, NibbleLayer> layers);
    }

    private final LayerRules rules;
    private final LightSectionTopology topology = new LightSectionTopology();
    private final Map<Section, NibbleLayer> updating = new HashMap<>();
    private volatile Map<Section, NibbleLayer> visible = Map.of();
    private final Map<Section, NibbleLayer> queued = new HashMap<>();
    private final Set<Section> retainedColumns = new HashSet<>();
    // CAL-3084: these layers are never used by propagation or by packets.
    private final Set<ChunkPos> here = new HashSet<>();
    private final Set<Section> departed = new HashSet<>();
    private final Map<ChunkPos,Map<Integer,NibbleLayer>> saveOnly = new HashMap<>();
    private boolean goesOn;
    void setGoesOn(boolean enabled){goesOn=enabled;}
    private final Set<Section> saveChanges = new HashSet<>();
    private final Set<Section> initialized = new HashSet<>();
    private final Set<Section> payloadChanged = new HashSet<>();
    private final Set<Section> touched = new HashSet<>();
    private boolean queuedWork;

    public BlockLightLayerStore() { this(null); }

    BlockLightLayerStore(LayerRules rules) { this.rules = rules; }

    public void updateSectionStatus(Section section, boolean empty) {
        updateSectionStatus(section,empty,false);
    }

    void updateSectionStatus(Section section, boolean empty, boolean leaving) {
        topology.update(section, empty, leaving?departed:null);
        // Vanilla visits the changed section, then its neighbors in XYZ order. Skylight must
        // preserve it: a lower new neighbor may inherit a layer allocated earlier in this call.
        initialize(section);
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            if ((dx | dy | dz) != 0) initialize(section.offset(dx, dy, dz));
        }
    }

    private void initialize(Section section) {
        // A removal cancelled by new occupancy is not a departure.
        if(!departed.isEmpty()&&topology.stateBits(section)!=0)departed.remove(section);
        if (!topology.stores(section) || updating.containsKey(section)) return;
        NibbleLayer retained=null;
        if(!saveOnly.isEmpty()){
            var column=new ChunkPos(section.x(),section.z());
            var savedOnlyColumn=saveOnly.get(column);
            if(savedOnlyColumn!=null){
                var old=savedOnlyColumn.remove(section.y());
                if(goesOn&&old!=null&&!queued.containsKey(section))retained=old.copy();
                if(savedOnlyColumn.isEmpty())saveOnly.remove(column);
            }
        }
        NibbleLayer saved = queued.get(section);
        // A freshly queued actual layer wins over the previous save-only
        // image. Outside trusted empty-server pregen, vanilla starts anew.
        updating.put(section, saved != null ? saved : retained != null ? retained :
                rules == null ? new NibbleLayer(0) : rules.create(section));
        initialized.add(section);
        if (rules != null) rules.added(section);
    }

    /** Null cancels the queued payload; an already allocated light layer is not cleared. */
    public void queueSectionData(Section section, NibbleLayer data) {
        Objects.requireNonNull(section, "section");
        if (data == null) {
            queued.remove(section);
        } else {
            queued.put(section, data.copy());
            queuedWork = true;
        }
    }

    /** Switch retention for later removal; switching it off does not purge existing queued data. */
    public void retainData(ChunkPos chunk, boolean retain) {
        var column = new Section(chunk.x(), 0, chunk.z());
        if (retain) retainedColumns.add(column);
        else retainedColumns.remove(column);
    }

    /** Queued first, otherwise the most recently published section layer. Returns a copy. */
    public Optional<NibbleLayer> dataForPacket(Section section) {
        var pending = queued.get(section);
        return copy(pending != null ? pending : visible.get(section));
    }

    Optional<NibbleLayer> dataForSave(Section section) {
        var pending=queued.get(section);
        var live=pending!=null?pending:visible.get(section);
        if(live!=null||saveOnly.isEmpty())return copy(live);
        var savedOnlyColumn=saveOnly.get(new ChunkPos(section.x(),section.z()));
        return savedOnlyColumn==null?Optional.empty():copy(savedOnlyColumn.get(section.y()));
    }

    void setHere(ChunkPos column,boolean present) {
        if(present)here.add(column);
        else {
            here.remove(column);
            // Its own departing document has already been saved by the owner.
            saveOnly.remove(column);
        }
    }

    boolean hasSaveOnly(){return !saveOnly.isEmpty();}

    /** Sky can change in an absent layer because of an edit far above.
     * Invalidate only columns whose active light changed this run, and whose
     * checked blocks were in that column or an adjacent one (D2657). */
    void dropChangedSaveOnly(Set<ChunkPos> checked) {
        if(saveOnly.isEmpty()||checked.isEmpty())return;
        var changedColumns=new HashSet<ChunkPos>();
        for(var s:topology.pendingChanges())changedColumns.add(new ChunkPos(s.x(),s.z()));
        for(var s:payloadChanged)changedColumns.add(new ChunkPos(s.x(),s.z()));
        changedColumns.removeIf(c->{
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                if(checked.contains(new ChunkPos(c.x()+dx,c.z()+dz)))return false;
            return true;
        });
        for(var c:changedColumns){
            var invalid=saveOnly.remove(c);
            if(invalid!=null)
                for(int y:invalid.keySet())saveChanges.add(new Section(c.x(),y,c.z()));
        }
    }

    public Optional<NibbleLayer> visibleLayer(Section section) { return copy(visible.get(section)); }
    public Optional<NibbleLayer> updatingLayer(Section section) { return copy(updating.get(section)); }
    public Optional<NibbleLayer> queuedLayer(Section section) { return copy(queued.get(section)); }
    public Set<Section> queuedSections() { return Set.copyOf(queued.keySet()); }
    public Set<Section> visibleSections() { return Set.copyOf(visible.keySet()); }
    public Set<Section> updatingSections() { return Set.copyOf(updating.keySet()); }
    public LightSectionTopology.Pending topology() { return topology.pending(); }
    // Native storage's inconsistency bit is for membership/queued data.
    // A direct light write marks payload/callback sets, not this bit.
    public boolean hasInconsistencies() {
        return topology.hasWork() || queuedWork;
    }

    // The Java light worker must also publish dirty payloads and saves even
    // where the structural storage bit is clear.
    boolean hasPendingPublication() {
        return hasInconsistencies() || !payloadChanged.isEmpty() || !touched.isEmpty() || !saveChanges.isEmpty();
    }

    boolean stores(BlockPos pos) { return updating.containsKey(section(pos)); }
    boolean stores(Section section) { return updating.containsKey(section); }
    NibbleLayer borrowedUpdatingLayer(Section section) { return updating.get(section); }

    int storedLevel(BlockPos pos) {
        var layer = updating.get(section(pos));
        return layer == null ? 0 : layer.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
    }

    /** Does not use a pending queued layer: readers see the published light value at the block. */
    public int visibleLevel(BlockPos input) {
        BlockPos pos = BlockPos.unpack(input.pack());
        var layer = visible.get(section(pos));
        return layer == null ? 0 : layer.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
    }

    boolean visibleHorizontalRows(ChunkPos column,int firstSection,int sections,byte[] rows){
        var seen=visible; // exact published, never queued/updating/save-only layers
        for(int i=0;i<sections;i++){
            var layer=seen.get(new Section(column.x(),firstSection+i,column.z()));
            if(layer==null)java.util.Arrays.fill(rows,i<<4,(i+1)<<4,(byte)0);
            else if(!layer.copyHorizontalRows(rows,i<<4))return false;
        }
        return true;
    }

    /** A voxel write updates the owner map without altering the published snapshot. */
    public void setStoredLevel(BlockPos input, int value) {
        if (value < 0 || value > 15) throw new IllegalArgumentException("light value must be 0..15");
        BlockPos pos = BlockPos.unpack(input.pack());
        Section section = section(pos);
        layerToWrite(section).set(pos.x() & 15, pos.y() & 15, pos.z() & 15, value);
        for (int x = (pos.x() - 1) >> 4; x <= (pos.x() + 1) >> 4; x++) {
            for (int y = (pos.y() - 1) >> 4; y <= (pos.y() + 1) >> 4; y++) {
                for (int z = (pos.z() - 1) >> 4; z <= (pos.z() + 1) >> 4; z++) touched.add(new Section(x, y, z));
            }
        }
    }

    NibbleLayer borrowedUpdatingLayerForWrite(Section section) {
        return stores(section) ? layerToWrite(section) : null;
    }

    void fillStoredLayer(Section section, int value) {
        if (value < 0 || value > 15) throw new IllegalArgumentException("light value must be 0..15");
        layerToWrite(section).fillWith(value);
    }

    void fillEmptyLayer(Section section, int value) {
        var layer = updating.get(section);
        if (layer != null && layer.isEmpty()) fillStoredLayer(section, value);
    }

    private NibbleLayer layerToWrite(Section section) {
        NibbleLayer current = updating.get(section);
        if (current == null) throw new IllegalArgumentException("section is not storing light");
        if (payloadChanged.add(section) && !initialized.contains(section)) {
            current = current.copy();
            updating.put(section, current);
        }
        return current;
    }

    public Publication publish() {
        var before = topology.pending();
        if (before.inconsistent() || queuedWork) {
            queuedWork = false;
            for (Section section : before.pendingRemoval()) {
                NibbleLayer saved = queued.remove(section);
                NibbleLayer removed = updating.remove(section);
                var retain=saved==null?removed:saved;
                if (retainedColumns.contains(new Section(section.x(), 0, section.z()))) {
                    if (retain != null) queued.put(section, retain);
                }else if(departed.contains(section)&&here.contains(new ChunkPos(section.x(),section.z()))
                        &&retain!=null&&!retain.isEmpty()){
                    saveOnly.computeIfAbsent(new ChunkPos(section.x(),section.z()),ignored->new HashMap<>())
                            .put(section.y(),retain.compactedCopy());
                }
            }
            if (rules != null) {
                // Top-section recalculation must run after every obsolete layer was detached.
                for (Section section : before.pendingRemoval()) rules.removed(section);
            }
            var pending = queued.entrySet().iterator();
            while (pending.hasNext()) {
                var entry = pending.next();
                var old = updating.get(entry.getKey());
                if (old == null) continue;
                if (old != entry.getValue()) {
                    updating.put(entry.getKey(), entry.getValue());
                    payloadChanged.add(entry.getKey());
                }
                pending.remove();
            }
        }
        departed.clear();
        var membership = topology.publish();
        var changed = new HashSet<>(membership.changed());
        changed.addAll(payloadChanged);
        if (!changed.isEmpty()) {
            visible = Map.copyOf(updating);
            if (rules != null) rules.published(visible);
        }
        var notifications = new HashSet<>(membership.notificationTargets());
        notifications.addAll(touched);
        // For live Java persistence a save-only invalidation is a real document
        // change, but it is not a packet update or a change to active storage.
        changed.addAll(saveChanges);
        saveChanges.clear();
        var published = new Publication(membership.removed(), changed, notifications, visible.keySet());
        initialized.clear();
        payloadChanged.clear();
        touched.clear();
        return published;
    }

    private static Section section(BlockPos pos) { return new Section(pos.x() >> 4, pos.y() >> 4, pos.z() >> 4); }
    private static Optional<NibbleLayer> copy(NibbleLayer data) {
        return data == null ? Optional.empty() : Optional.of(data.copy());
    }
}
