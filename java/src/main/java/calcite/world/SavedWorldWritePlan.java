package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.LightSectionTopology.Section;
import calcite.world.SavedChunkFeed.LoadedChunk;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Detached, explicitly applied state of a saved-world edit batch. Caller must exclusively own
 * all target regions; no automatic saves are installed. A cross-region commit is not a transaction.
 */
public final class SavedWorldWritePlan {
    public record Region(int x, int z) {
        public static Region containing(ChunkPos chunk) { return new Region(chunk.regionX(), chunk.regionZ()); }
    }

    record Entry(ChunkPos position, String expectedDigest, byte[] binary) {
        Entry {
            Objects.requireNonNull(expectedDigest, "the chunk must have an original source");
            binary = binary.clone();
        }
        @Override public byte[] binary() { return binary.clone(); }
    }

    private final List<Entry> entries;
    SavedWorldWritePlan(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        if (this.entries.stream().map(Entry::position).distinct().count() != this.entries.size())
            throw new IllegalArgumentException("duplicate chunk in save plan");
    }

    public List<ChunkPos> chunks() { return entries.stream().map(Entry::position).toList(); }

    /**
     * Compare every existing chunk to its exact input bytes before writing any member.
     * Holds the region handles' locks across validation and publication. I/O failures can
     * leave a partial multi-region commit; inspect the affected save rather than replaying this plan.
     */
    public void writeTo(Map<Region, AnvilRegionFile> ownedRegions, AnvilCompression compression, int timestamp) throws IOException {
        writeTo(ownedRegions, compression, timestamp, () -> {});
    }

    void writeTo(Map<Region, AnvilRegionFile> ownedRegions, AnvilCompression compression, int timestamp,
                 Runnable beginWrite) throws IOException {
        Objects.requireNonNull(compression, "compression");
        var regions = Map.copyOf(ownedRegions);
        var ordered = entries.stream().map(e -> Region.containing(e.position)).distinct().sorted(
                Comparator.comparingInt(Region::x).thenComparingInt(Region::z)).toList();
        for (var region : ordered) {
            if (!regions.containsKey(region)) throw new IOException("save is missing owned region " + region);
        }
        acquire(ordered, 0, regions, compression, timestamp, beginWrite);
    }

    private void acquire(List<Region> keys, int at, Map<Region, AnvilRegionFile> regions, AnvilCompression compression,
                         int timestamp, Runnable beginWrite) throws IOException {
        if (at < keys.size()) {
            var file = regions.get(keys.get(at));
            synchronized (file) { acquire(keys, at + 1, regions, compression, timestamp, beginWrite); }
            return;
        }
        for (var entry : entries) {
            var file = regions.get(Region.containing(entry.position));
            file.checkReplacePreflight(entry.position);
            var current = file.read(entry.position);
            if (current.isEmpty() || !entry.expectedDigest.equals(digest(current.get())))
                throw new IOException("saved chunk no longer matches the source snapshot at " + entry.position);
        }
        // Compression can fail even if a region's metadata is sound; finish it before any write.
        var batches = new LinkedHashMap<Region,List<AnvilRegionFile.EncodedChunk>>();
        for (var entry : entries) {
            var region = Region.containing(entry.position);
            batches.computeIfAbsent(region, ignored -> new ArrayList<>())
                    .add(new AnvilRegionFile.EncodedChunk(entry.position, compression.compress(entry.binary)));
        }
        for (var batch : batches.entrySet()) {
            var file = regions.get(batch.getKey());
            for (var chunk : batch.getValue()) file.checkEncodedReplacePreflight(chunk.position(), chunk.packed().length, compression);
        }
        if (!entries.isEmpty()) beginWrite.run();
        for (var batch : batches.entrySet())
            regions.get(batch.getKey()).writePreflightBatch(batch.getValue(), compression, timestamp);
    }

    static Entry prepare(LoadedChunk c, Set<Integer> lightChanges, Set<Integer> blockChanges,
                         WorldLighting engine, boolean hasSky) throws IOException {
        var result = project(c, c.originalDocument(), lightChanges, blockChanges, engine, hasSky);
        byte[] bytes = result.bytes();
        if (!ChunkNbtDocument.read(bytes).position().equals(c.position())) throw new IOException("save moved a chunk");
        return new Entry(c.position(), c.sourceDigest(), bytes);
    }

    /** A grouped inline region save may differ only in ordinary clock
     * metadata and the light of a pre-existing FULL body. Compare every
     * other root/section field, including order of non-light section
     * bodies, so the grouped path cannot omit palette/POI/entity/tick work.
     * Outside the dimension's light span (and sky on a skyless realm),
     * preserve the input exactly. */
    public static boolean ordinaryLightBody(ChunkNbtDocument before,ChunkNbtDocument after,
                                            SavedChunkFeed.Dimension dimension) {
        if(before==null||after==null||!before.rootName().equals(after.rootName())
                ||!before.position().equals(after.position()))return false;
        var a=new LinkedHashMap<>(before.tag().children());
        var b=new LinkedHashMap<>(after.tag().children());
        for(String field:List.of("LastUpdate","InhabitedTime")){a.remove(field);b.remove(field);}
        if(a.equals(b))return true;
        if(!(a.get("isLightOn") instanceof calcite.wire.NbtCodec.ByteTag lit)||lit.value()==0)return false;
        a.remove("sections");b.remove("sections");
        if(!a.equals(b))return false;
        try{
            return groupBodies(before,dimension,false).equals(groupBodies(after,dimension,false));
        }catch(IllegalArgumentException malformed){
            return false;
        }
    }

    private static List<CompoundTag> groupBodies(ChunkNbtDocument doc,SavedChunkFeed.Dimension dimension,boolean terrain){
        var out=new ArrayList<CompoundTag>();
        var seen=new java.util.HashSet<Integer>();
        for(var section:doc.sections()){
            int y=section.y();
            if(!seen.add(y))throw new IllegalArgumentException("duplicate light section");
            var fields=new LinkedHashMap<>(section.tag().children());
            if(y>=dimension.minSection()-1&&y<=dimension.minSection()+dimension.sections()){
                fields.remove("BlockLight");
                if(dimension.hasSky())fields.remove("SkyLight");
                if(terrain&&y>=dimension.minSection()&&y<dimension.minSection()+dimension.sections())
                    fields.remove("block_states");
                if(fields.size()==1)continue; // no immutable body to alter
            }
            out.add(new CompoundTag(fields));
        }
        return List.copyOf(out);
    }

    /** The native ordinary region writer also groups safe terrain changes.
     * Every changed stock state must be free of POI and block-entity
     * ownership on both sides. Other root data, biome palettes, schedules
     * and non-light/non-block section bodies are unchanged. This is not a
     * substitute for the storage owner's physical source/sidecar checks. */
    public static boolean ordinaryTerrainBody(ChunkNbtDocument before,ChunkNbtDocument after,
                                              SavedChunkFeed.Dimension dimension) {
        return ordinaryTerrainBody(before,after,dimension,false);
    }

    /** Same exact ordinary FULL body bound, but require precisely one
     * positive dry workstation change and no other block-state edit.
     * The independently verified existing POI addition is still required
     * before any paired durable checkpoint is selected. */
    static boolean ordinaryWorkstationAdditionBody(ChunkNbtDocument before,ChunkNbtDocument after,
                                                    SavedChunkFeed.Dimension dimension) {
        return ordinaryTerrainBody(before,after,dimension,true);
    }

    private static boolean ordinaryTerrainBody(ChunkNbtDocument before,ChunkNbtDocument after,
                                                SavedChunkFeed.Dimension dimension,boolean workstation) {
        if(!workstation&&ordinaryLightBody(before,after,dimension))return true;
        if(before==null||after==null||!before.rootName().equals(after.rootName())
                ||!before.position().equals(after.position()))return false;
        var a=new LinkedHashMap<>(before.tag().children());
        var b=new LinkedHashMap<>(after.tag().children());
        if(!(a.get("isLightOn") instanceof calcite.wire.NbtCodec.ByteTag lit)||lit.value()==0)return false;
        for(String field:List.of("LastUpdate","InhabitedTime","sections","Heightmaps")){
            a.remove(field);b.remove(field);
        }
        if(!a.equals(b)||!ordinaryHeightmaps(before,after))return false;
        try{
            if(!groupBodies(before,dimension,true).equals(groupBodies(after,dimension,true)))return false;
            var oldRows=new java.util.HashMap<Integer,ChunkSectionNbt>();
            var newRows=new java.util.HashMap<Integer,ChunkSectionNbt>();
            for(var section:before.sections())oldRows.put(section.y(),section);
            for(var section:after.sections())newRows.put(section.y(),section);
            var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
            boolean changed=false;
            for(int y=dimension.minSection();y<dimension.minSection()+dimension.sections();y++){
                var old=oldRows.get(y);var next=newRows.get(y);
                if(Objects.equals(old==null?null:old.tag().children().get("block_states"),
                                  next==null?null:next.tag().children().get("block_states")))continue;
                var from=old==null?null:old.palette(RuntimePalette.Kind.BLOCK_STATES,blocks).orElse(null);
                var to=next==null?null:next.palette(RuntimePalette.Kind.BLOCK_STATES,blocks).orElse(null);
                for(int i=0;i<4096;i++){
                    int prior=from==null?0:from.get(i),updated=to==null?0:to.get(i);
                    if(prior==updated)continue;
                    if(BlockEntityStates.hasBlockEntity(prior)||BlockEntityStates.hasBlockEntity(updated))return false;
                    int oldPoi=StockPoiStates.type(prior),newPoi=StockPoiStates.type(updated);
                    if(workstation){
                        if(changed||oldPoi>=0||!StockPoiStates.dryWorkstation(newPoi))return false;
                    }else if(oldPoi>=0||newPoi>=0)return false;
                    changed=true;
                }
            }
            // Heightmap-only changes or palette recoding are not this
            // ordinary block-edit subset.
            return changed;
        }catch(IllegalArgumentException malformed){
            return false;
        }
    }

    /** A current periodic queue owner's immutable FULL snapshot has only
     * native tick rows and the ordinary clock/inhabited metadata changed.
     * A canonical source and result are essential: do not discard hidden
     * extension fields, normalize aliases, foreign rows or partial lists. */
    static boolean ordinaryQueueBody(ChunkNbtDocument before,ChunkNbtDocument after,SavedChunkTicks codec){
        if(before==null||after==null||!before.rootName().equals(after.rootName())
                ||!before.position().equals(after.position()))return false;
        var a=new LinkedHashMap<>(before.tag().children());var b=new LinkedHashMap<>(after.tag().children());
        if(!(a.get("isLightOn") instanceof calcite.wire.NbtCodec.ByteTag lit)||lit.value()==0)return false;
        if(!(b.get("LastUpdate") instanceof calcite.wire.NbtCodec.LongTag)
                ||!(b.get("InhabitedTime") instanceof calcite.wire.NbtCodec.LongTag))return false;
        try{
            var old=codec.pack(0,codec.read(before.position(),before.tag())).children();
            var next=codec.pack(0,codec.read(after.position(),after.tag())).children();
            for(String field:List.of("block_ticks","fluid_ticks")){
                Tag prior=a.remove(field),changed=b.remove(field);
                if(prior!=null&&!prior.equals(old.get(field))||!Objects.equals(changed,next.get(field)))return false;
            }
        }catch(IllegalArgumentException malformed){return false;}
        for(String field:List.of("LastUpdate","InhabitedTime")){a.remove(field);b.remove(field);}
        return a.equals(b);
    }

    private static boolean ordinaryHeightmaps(ChunkNbtDocument before,ChunkNbtDocument after){
        var old=before.tag().children().get("Heightmaps");
        var next=after.tag().children().get("Heightmaps");
        if(Objects.equals(old,next))return true;
        if(old!=null&&!(old instanceof CompoundTag)||!(next instanceof CompoundTag updated))return false;
        var a=new LinkedHashMap<String,Tag>();
        if(old instanceof CompoundTag previous)a.putAll(previous.children());
        var b=new LinkedHashMap<>(updated.children());
        for(var kind:List.of(WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,
                WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,WorldChunk.Heightmap.WORLD_SURFACE)){
            var prior=a.remove(kind.name());var value=b.remove(kind.name());
            if(!Objects.equals(prior,value)&&!(value instanceof LongArrayTag))return false;
        }
        return a.equals(b);
    }

    /** Project the owner's current body and published light onto the latest document. */
    static ChunkNbtDocument project(LoadedChunk c, ChunkNbtDocument original,
                                    Set<Integer> lightChanges, Set<Integer> blockChanges,
                                    WorldLighting engine, boolean hasSky) {
        var registry = VanillaWorldRegistries.v26_4_1();
        var result = original;
        var affected = new TreeSet<>(lightChanges);
        affected.addAll(blockChanges);
        for (int y : affected) {
            var existed = original.section(y);
            var section = existed.orElseGet(() -> ChunkSectionNbt.create(y));
            if (blockChanges.contains(y)) section = c.world().copySectionPalettes(section, registry.blockStates(), registry.biomes());
            if (lightChanges.contains(y)) {
                var at = new Section(c.position().x(), y, c.position().z());
                var block = savedLayer(engine, false, at);
                var sky = hasSky ? savedLayer(engine, true, at) : null;
                section = section.withLight(false, block);
                if (hasSky) section = section.withLight(true, sky);
                // A section that had only light can disappear when that layer is removed.
                // Preserve original section entries (including unknown tags) even if now empty.
                if (existed.isEmpty() && !blockChanges.contains(y) && block == null && sky == null) continue;
            }
            result = result.withSection(section);
        }
        if (!blockChanges.isEmpty()) {
            var root = new LinkedHashMap<>(result.tag().children());
            var maps = new LinkedHashMap<String, Tag>();
            if (root.get("Heightmaps") instanceof CompoundTag saved) maps.putAll(saved.children());
            for (var kind : List.of(WorldChunk.Heightmap.OCEAN_FLOOR, WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,
                    WorldChunk.Heightmap.MOTION_BLOCKING, WorldChunk.Heightmap.WORLD_SURFACE))
                maps.put(kind.name(), new LongArrayTag(c.world().heightWords(kind)));
            root.put("Heightmaps", new CompoundTag(maps));
            result = result.withTag(new CompoundTag(root));
        }
        return result;
    }

    private static NibbleLayer savedLayer(WorldLighting engine, boolean sky, Section s) {
        return engine.dataForSave(sky,s).filter(layer -> !layer.isEmpty()).orElse(null);
    }

    static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError("SHA-256 required by Java", unavailable);
        }
    }
}
