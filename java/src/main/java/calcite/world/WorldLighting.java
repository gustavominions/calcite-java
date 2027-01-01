package calcite.world;

import calcite.world.LightSectionTopology.Section;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The dimension's combined light service. A region owner supplies chunks and source maps,
 * schedules drains, and decides how to dispatch publication notifications and persistence.
 */
public final class WorldLighting {
    @FunctionalInterface public interface Chunks {
        WorldChunk get(ChunkPos position);
    }

    public record Run(int drainedEntries, BlockLightLayerStore.Publication block,
                      Optional<BlockLightLayerStore.Publication> sky) {}

    /** Saved layers in bottom-minus-one order; null entries mean absent rather than empty. */
    public record Arrival(ChunkPos position, boolean savedLit, List<NibbleLayer> block, List<NibbleLayer> sky) {
        public Arrival {
            Objects.requireNonNull(position, "position");
            block = copyLayers(block);
            sky = copyLayers(sky);
        }

        private static List<NibbleLayer> copyLayers(List<NibbleLayer> layers) {
            var copy = new ArrayList<NibbleLayer>(layers.size());
            for (var layer : layers) copy.add(layer == null ? null : layer.copy());
            return Collections.unmodifiableList(copy);
        }
    }

    private final int minSection, sections;
    private final LightStates states;
    private final Chunks chunks;
    private final PersistentSkyLight.SourceChunks sources;
    private final PersistentBlockLight block;
    private final PersistentSkyLight sky;
    private final boolean stableChunks;
    private boolean reading;
    private long validChunks;
    private long[] chunkKeys;
    private WorldChunk[] chunkRefs;
    private ChunkPos freshCenter;
    private FreshPhase freshPhase;
    private enum FreshPhase { INITIALIZED, PROPAGATED, DRAINED }

    public WorldLighting(int minY, int sections, boolean hasSky, LightStates states, Chunks chunks,
                         PersistentSkyLight.SourceChunks sources) {
        this(minY,sections,hasSky,states,chunks,sources,false);
    }

    WorldLighting(int minY,int sections,boolean hasSky,LightStates states,Chunks chunks,
                  PersistentSkyLight.SourceChunks sources,boolean stableChunks) {
        this(minY,sections,hasSky,states,chunks,sources,stableChunks,false);
    }

    /** Explicit package-local A/B construction. Production holders
     * keep their original default until the native seed pass is measured. */
    WorldLighting(int minY,int sections,boolean hasSky,LightStates states,Chunks chunks,
                  PersistentSkyLight.SourceChunks sources,boolean stableChunks,boolean nativeSkySeedPass) {
        this(minY,sections,hasSky,states,chunks,sources,stableChunks,nativeSkySeedPass,stableChunks&&states==LightStates.vanilla26_4_1());
    }

    WorldLighting(int minY,int sections,boolean hasSky,LightStates states,Chunks chunks,
                  PersistentSkyLight.SourceChunks sources,boolean stableChunks,boolean nativeSkySeedPass,boolean nativePairs) {
        this.stableChunks=stableChunks;
        if ((minY & 15) != 0 || minY < -2032 || sections < 1 || sections > (2032 - minY) / 16)
            throw new IllegalArgumentException("light sections must fit within -2032 to 2032");
        minSection = minY >> 4;
        this.sections = sections;
        this.states = Objects.requireNonNull(states, "light states");
        this.chunks = Objects.requireNonNull(chunks, "chunks");
        this.sources = Objects.requireNonNull(sources, "sky-source chunks");
        block = new PersistentBlockLight(states, this::state,nativePairs);
        sky = hasSky ? new PersistentSkyLight(states, this::state, sources,nativeSkySeedPass,nativePairs) : null;
    }

    /**
     * The fresh INITIALIZE_LIGHT batch. The generation owner must supply a complete 3×3 after
     * features, with no saved light to queue. This does not spread sources or admit a full chunk.
     */
    static WorldLighting initializeFreshNeighborhood(ChunkPos center, Map<ChunkPos, WorldChunk> decorated,
                                                      boolean hasSky) {
        return initializeFreshNeighborhood(center, decorated, hasSky, LightStates.vanilla26_4_1(), true);
    }

    /** Initialize an explicit terrain registry; the caller still owns saving and client admission. */
    public static WorldLighting initializeFreshNeighborhood(ChunkPos center, Map<ChunkPos, WorldChunk> decorated,
                                                            boolean hasSky, LightStates states) {
        return initializeFreshNeighborhood(center, decorated, hasSky, states, false);
    }

    private static WorldLighting initializeFreshNeighborhood(ChunkPos center, Map<ChunkPos, WorldChunk> decorated,
                                                             boolean hasSky, LightStates states, boolean stock) {
        Objects.requireNonNull(center, "center");
        Objects.requireNonNull(decorated, "decorated");
        Objects.requireNonNull(states, "light states");
        var middle = decorated.get(center);
        if (decorated.size() != 9 || middle == null)
            throw new IllegalArgumentException("expected nine decorated light columns");
        var columns = new LinkedHashMap<ChunkPos, WorldChunk>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var pos = new ChunkPos(Math.addExact(center.x(), dx), Math.addExact(center.z(), dz));
            var column = decorated.get(pos);
            if (column == null || column.minY() != middle.minY() || column.sectionCount() != middle.sectionCount())
                throw new IllegalArgumentException("missing or mismatched decorated light column");
            if (column.blockRegistrySize() != states.stateCount())
                throw new IllegalArgumentException(stock ? "stock lighting needs a stock block registry"
                        : "lighting table does not match the block registry");
            columns.put(pos, column);
        }
        var sources = new LinkedHashMap<ChunkPos, SkyLightSources>();
        for (var entry : columns.entrySet()) {
            var source = new SkyLightSources(entry.getValue(), states);
            source.fillFrom();
            sources.put(entry.getKey(), source);
        }
        var light = new WorldLighting(middle.minY(), middle.sectionCount(), hasSky, states, columns::get, sources::get,true);
        // Tell all occupied sections before the single initialize drain, X before Z.
        for (var pos : columns.keySet()) light.initializeChunkSections(pos);
        light.runLightUpdates();
        for (var pos : columns.keySet()) {
            light.setLightEnabled(pos, false);
            light.retainData(pos, false);
        }
        light.freshCenter = center;
        light.freshPhase = FreshPhase.INITIALIZED;
        return light;
    }

    private int state(int x, int y, int z) {
        int cx=x>>4,cz=z>>4;
        WorldChunk chunk;
        if(!reading)chunk=chunks.get(new ChunkPos(cx,cz));
        else{
            if(chunkKeys==null){chunkKeys=new long[64];chunkRefs=new WorldChunk[64];}
            int slot=(cx*73856093^cz*19349663)&63;
            long bit=1L<<slot,key=((long)cx<<32)|(cz&0xffff_ffffL);
            if((validChunks&bit)!=0&&chunkKeys[slot]==key)chunk=chunkRefs[slot];
            else{
                chunk=chunks.get(new ChunkPos(cx,cz));
                chunkKeys[slot]=key;chunkRefs[slot]=chunk;validChunks|=bit;
            }
        }
        return chunk == null ? FixedBlockLight.MISSING_CHUNK_STATE : chunk.block(x & 15, y, z & 15);
    }

    public void updateSectionStatus(Section section, boolean empty) {
        block.updateSectionStatus(section, empty);
        if (sky != null) sky.updateSectionStatus(section, empty);
    }

    public void initializeChunkSections(ChunkPos position) {
        var chunk = Objects.requireNonNull(chunks.get(position), "chunk");
        requireRegistry(chunk);
        for (int i = 0; i < chunk.sectionCount(); i++) {
            if (chunk.counts(i).nonEmpty() != 0)
                updateSectionStatus(new Section(position.x(), (chunk.minY() >> 4) + i, position.z()), false);
        }
    }

    /**
     * Complete one admitted set of body arrivals. The owner supplies the section order after
     * checking its neighboring holders. Queue in arrival order, tell sections in that chosen
     * order, publish one initialize drain, then enable saved light and release retention.
     */
    public Run initializeArrivals(List<Arrival> arrived, List<ChunkPos> sectionOrder) {
        var arrivals = List.copyOf(arrived);
        var order = List.copyOf(sectionOrder);
        var positions = new HashSet<ChunkPos>();
        if (arrivals.isEmpty()) throw new IllegalArgumentException("empty light arrival batch");
        for (var arrival : arrivals) {
            var at = arrival.position();
            if (!positions.add(at)) throw new IllegalArgumentException("duplicate light arrival");
            var body = Objects.requireNonNull(chunks.get(at), "arrival column");
            requireRegistry(body);
            if (body.minY() != minSection * 16 || body.sectionCount() != sections
                    || arrival.block().size() != sections + 2 || arrival.sky().size() != (sky == null ? 0 : sections + 2))
                throw new IllegalArgumentException("saved light does not cover the owner column");
            if (sky != null) Objects.requireNonNull(sources.get(at), "arrival sky sources").requireBody(body);
        }
        if (order.size() != positions.size() || !positions.equals(new HashSet<>(order)))
            throw new IllegalArgumentException("section order must cover the arrivals exactly once");
        for (var arrival : arrivals) {
            block.setHere(arrival.position(),true);
            if(sky!=null)sky.setHere(arrival.position(),true);
            queueArrival(arrival);
        }
        for (var at : order) initializeChunkSections(at);
        var published = runLightUpdates();
        for (var arrival : arrivals) {
            setLightEnabled(arrival.position(), arrival.savedLit());
            retainData(arrival.position(), false);
        }
        return published;
    }

    private void queueArrival(Arrival arrival) {
        boolean retained = false;
        var at = arrival.position();
        for (int i = 0; i < sections + 2; i++) {
            var blocked = arrival.block().get(i);
            var daylight = sky == null ? null : arrival.sky().get(i);
            if (blocked == null && daylight == null) continue;
            if (!retained) {
                retainData(at, true);
                retained = true;
            }
            var section = new Section(at.x(), minSection - 1 + i, at.z());
            if (blocked != null) queueSectionData(false, section, blocked);
            if (daylight != null) queueSectionData(true, section, daylight);
        }
    }

    public void setLightEnabled(ChunkPos position, boolean enabled) {
        block.setLightEnabled(position, enabled);
        if (sky != null) sky.setLightEnabled(position, enabled);
    }

    /** Native Light.set_goes_on, restricted by the server's bulk pregen owner. */
    void setGoesOn(boolean enabled){
        block.setGoesOn(enabled);if(sky!=null)sky.setGoesOn(enabled);
    }

    public void retainData(ChunkPos chunk, boolean retain) {
        block.retainData(chunk, retain);
        if (sky != null) sky.retainData(chunk, retain);
    }

    /**
     * Withdraw a column after its owner removes the chunk and its sky sources. Pending saved
     * layers are cancelled; the next drain keeps only layers still referenced by nearby data.
     */
    public void forgetChunk(ChunkPos position) {
        Objects.requireNonNull(position, "position");
        if (chunks.get(position) != null || sky != null && sources.get(position) != null)
            throw new IllegalStateException("remove the column and its sky sources before withdrawing light");
        block.setHere(position,false);
        if(sky!=null)sky.setHere(position,false);
        retainData(position, false);
        setLightEnabled(position, false);
        for (int y = minSection - 1; y <= minSection + sections; y++) {
            var at = new Section(position.x(), y, position.z());
            queueSectionData(false, at, null);
            queueSectionData(true, at, null);
        }
        for (int y = minSection; y < minSection + sections; y++){
            var section=new Section(position.x(),y,position.z());
            block.updateSectionStatus(section,true,true);
            if(sky!=null)sky.updateSectionStatus(section,true,true);
        }
        if (position.equals(freshCenter)) {
            freshCenter = null;
            freshPhase = null;
        }
    }

    private record OccupancyChange(Section section, boolean empty) {}

    /**
     * Tell this engine about an installed replacement for an initialized column. The owner
     * supplies relative section indices, in order, for every section it replaced. This queues
     * work without draining it or publishing anything to clients.
     */
    public int replaceChunkSections(ChunkPos position, WorldChunk previous, List<Integer> replaced) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(previous, "previous");
        var current = Objects.requireNonNull(chunks.get(position), "replacement column");
        requireRegistry(previous);
        requireRegistry(current);
        if (previous.minY() != minSection * 16 || current.minY() != previous.minY()
                || previous.sectionCount() != sections || current.sectionCount() != sections)
            throw new IllegalArgumentException("replacement does not match light column bounds");
        int packedLimit = 1 << 21;
        if (position.x() < -packedLimit || position.x() >= packedLimit
                || position.z() < -packedLimit || position.z() >= packedLimit)
            throw new IllegalArgumentException("replacement column lies outside packed block positions");
        var source = sky == null ? null : Objects.requireNonNull(sources.get(position), "sky sources");
        if (source != null) source.requireBody(previous);
        var indices = List.copyOf(replaced);
        var seen = new boolean[sections];
        for (int i : indices) {
            Objects.checkIndex(i, sections);
            if (seen[i]) throw new IllegalArgumentException("duplicate replacement section");
            seen[i] = true;
        }

        var changes = new ArrayList<OccupancyChange>();
        var checks = new ArrayList<BlockPos>();
        for (int i : indices) {
            boolean wasEmpty = previous.counts(i).nonEmpty() == 0, empty = current.counts(i).nonEmpty() == 0;
            if (wasEmpty && empty) continue;
            int sy = minSection + i;
            if (wasEmpty != empty) changes.add(new OccupancyChange(new Section(position.x(), sy, position.z()), empty));
            int low = sy << 4;
            for (int y = low; y < low + 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int before = previous.block(x, y, z), after = current.block(x, y, z);
                if (LightStateChanges.differ(states, before, after))
                    checks.add(new BlockPos((position.x() << 4) + x, y, (position.z() << 4) + z));
            }
        }
        if (source != null) source.rebind(previous, current);
        for (var change : changes) updateSectionStatus(change.section(), change.empty());
        for (var at : checks) {
            if (source != null) source.update(at.x() & 15, at.y(), at.z() & 15);
            checkBlock(at);
        }
        return changes.size() + checks.size();
    }

    public void checkBlock(BlockPos position) {
        block.checkBlock(position);
        if (sky != null) sky.checkBlock(position);
    }

    public void propagateChunk(ChunkPos position) {
        block.propagateChunk(position, chunks.get(position));
        if (sky != null) sky.propagateChunk(position);
        if (position.equals(freshCenter)) freshPhase = FreshPhase.PROPAGATED;
    }

    boolean settledFreshCenter(TerrainHandoff.Unlit generated) {
        var pos = generated.position();
        return pos.equals(freshCenter) && freshPhase == FreshPhase.DRAINED && chunks.get(pos) == generated.column()
                && lightEnabled(pos) && !hasLightWork();
    }

    /** Apply a real edit once and notify the engines only when occupancy or light properties change. */
    public int editBlock(BlockPos position, int newState) {
        var pos = BlockPos.unpack(position.pack());
        ChunkPos column = pos.chunk();
        WorldChunk chunk = Objects.requireNonNull(chunks.get(column), "chunk");
        requireRegistry(chunk);
        int sectionIndex = (pos.y() - chunk.minY()) >> 4;
        if (sectionIndex < 0 || sectionIndex >= chunk.sectionCount()) return -1;
        Objects.checkIndex(newState, states.stateCount());
        // Validate the required source map before mutating chunk data.
        var source = sky == null ? null : Objects.requireNonNull(sources.get(column), "sky sources");
        boolean wasEmpty = chunk.counts(sectionIndex).nonEmpty() == 0;
        int old = chunk.setBlock(pos.x() & 15, pos.y(), pos.z() & 15, newState);
        if (old < 0) return -1;
        boolean empty = chunk.counts(sectionIndex).nonEmpty() == 0;
        if (wasEmpty != empty) updateSectionStatus(SkyLightLayerStore.section(pos), empty);
        if (LightStateChanges.differ(states, old, newState)) {
            if (source != null) source.update(pos.x() & 15, pos.y(), pos.z() & 15);
            checkBlock(pos);
        }
        return old;
    }

    private void requireRegistry(WorldChunk chunk) {
        if (chunk.blockRegistrySize() != states.stateCount())
            throw new IllegalArgumentException("lighting table does not match the block registry");
    }

    public void queueSectionData(boolean forSky, Section section, NibbleLayer data) {
        if (!forSky) block.queueSectionData(section, data);
        else if (sky != null) sky.queueSectionData(section, data);
    }

    public Run runLightUpdates() {
        // Production owners keep the tracked column set fixed for a synchronous drain.
        // Keep neither missing nor present references after returning to the owner.
        if(!stableChunks||reading)return drainLight();
        reading=true;validChunks=0;
        try{return drainLight();}
        finally{
            reading=false;validChunks=0;
            if(chunkRefs!=null)java.util.Arrays.fill(chunkRefs,null);
        }
    }

    private Run drainLight(){
        var b=block.runLightUpdates();
        var s=sky==null?null:sky.runLightUpdates();
        if(freshPhase==FreshPhase.PROPAGATED)freshPhase=FreshPhase.DRAINED;
        return s==null?new Run(b.drainedEntries(),b.publication(),Optional.empty()):
                new Run(b.drainedEntries()+s.drainedEntries(),b.publication(),Optional.of(s.publication()));
    }

    public boolean hasLightWork() { return block.hasLightWork() || sky != null && sky.hasLightWork(); }
    public boolean lightEnabled(ChunkPos c) { return block.lightEnabled(c) && (sky == null || sky.lightEnabled(c)); }

    public int lightValue(boolean forSky, BlockPos pos) {
        return !forSky ? block.lightValue(pos) : sky == null ? 0 : sky.lightValue(pos);
    }

    /** Immutable native flat light row pair; published stores determine
     * equivalence before the level lends this one shared reference. */
    public static final class HorizontalRows {
        private final byte[] sky,block;
        private HorizontalRows(byte[] sky,byte[] block){this.sky=sky;this.block=block;}
        boolean matches(HorizontalRows other){
            return other!=null&&java.util.Arrays.equals(sky,other.sky)&&java.util.Arrays.equals(block,other.block);
        }
        int value(boolean forSky,int y){return (forSky?sky:block)[y];}
    }

    HorizontalRows horizontalRows(ChunkPos column){
        var blockRows=new byte[sections<<4];var skyRows=new byte[sections<<4];
        if(!block.visibleHorizontalRows(column,minSection,sections,blockRows)
                ||sky!=null&&!sky.visibleHorizontalRows(column,minSection,sections,skyRows))return null;
        return new HorizontalRows(skyRows,blockRows);
    }

    public Optional<NibbleLayer> dataForPacket(boolean forSky, Section section) {
        return !forSky ? block.dataForPacket(section) : sky == null ? Optional.empty() : sky.dataForPacket(section);
    }

    Optional<NibbleLayer> dataForSave(boolean forSky,Section section){
        return !forSky?block.dataForSave(section):sky==null?Optional.empty():sky.dataForSave(section);
    }

    /** Native Light.handoff_data: exported like saved_data, not packet
     * light. Preserve null, implicit empty, explicit 2048-byte zero and
     * ordinary payloads separately. A prior save-only layer is imported
     * like a physical read, not reused as an active layer by its old id. */
    Arrival exportOwnerColumn(ChunkPos at){
        if(hasLightWork())throw new IllegalStateException("export while light is changing");
        var blocks=new ArrayList<NibbleLayer>(sections+2);
        var skies=new ArrayList<NibbleLayer>(sky==null?0:sections+2);
        for(int i=0;i<sections+2;i++){
            var section=new Section(at.x(),minSection-1+i,at.z());
            blocks.add(dataForSave(false,section).orElse(null));
            if(sky!=null)skies.add(dataForSave(true,section).orElse(null));
        }
        return new Arrival(at,lightEnabled(at),blocks,skies);
    }
    boolean matchesOwnerExport(Arrival wanted){
        var got=exportOwnerColumn(wanted.position());
        return got.savedLit()==wanted.savedLit()&&sameLayers(wanted.block(),got.block())&&sameLayers(wanted.sky(),got.sky());
    }
    private static boolean sameLayers(List<NibbleLayer> a,List<NibbleLayer> b){
        if(a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++){
            var x=a.get(i);var y=b.get(i);
            if(x==null||y==null){if(x!=y)return false;continue;}
            if(x.isEmpty()!=y.isEmpty()||!x.isEmpty()&&!java.util.Arrays.equals(x.toBytes(),y.toBytes()))return false;
        }
        return true;
    }

    public ChunkPacket.Light lightData(ChunkPos pos) {
        List<NibbleLayer> blocks = new ArrayList<>(sections + 2);
        List<NibbleLayer> skies = sky == null ? List.of() : new ArrayList<>(sections + 2);
        for (int i = 0; i < sections + 2; i++) {
            var section = new Section(pos.x(), minSection - 1 + i, pos.z());
            blocks.add(block.dataForPacket(section).orElse(null));
            if (sky != null) skies.add(sky.dataForPacket(section).orElse(null));
        }
        return ChunkPacket.Light.fromLayers(skies, blocks);
    }
}
