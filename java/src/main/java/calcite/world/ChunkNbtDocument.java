package calcite.world;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Named-root Anvil chunk document with structured section access. Unmodified data and its order
 * are preserved. Version conversion, world data packs and game-level loading policy are external.
 */
public final class ChunkNbtDocument {
    public static final int DATA_VERSION_26_4_1 = 5141;
    private final String name;
    private final CompoundTag root;
    // Typed version at construction/read, not a subsequently normalized
    // detached tag. It is not serialized or used by existing decoders.
    private final int sourceDataVersion;
    private volatile SavedStructureIndex stockStructures;
    private volatile StockBlockEntityRows stockBlockEntityRows;
    private record Geometry(SavedTemplateGeometry owner,SavedStructureIndex index) {}
    private volatile Geometry structureGeometry;

    SavedStructureIndex structureGeometry(SavedTemplateGeometry owner) {
        var cached=structureGeometry;
        if(cached==null||cached.owner()!=owner) {
            cached=new Geometry(owner,SavedStructureIndex.read(position(),root.children().get("structures"),true,owner));
            structureGeometry=cached;
        }
        return cached.index();
    }

    public SavedStructureIndex stockStructures() {
        var cached=stockStructures;
        if(cached==null)stockStructures=cached=SavedStructureIndex.read(position(),root.children().get("structures"));
        return cached;
    }

    private StockBlockEntityRows stockBlockEntityRows(){
        var index=stockBlockEntityRows;
        if(index==null)stockBlockEntityRows=index=StockBlockEntityRows.read(this);
        return index;
    }

    /** Existing saved-row read for the current immutable held document.
     * Unproved lists use the exact previous first matching typed coordinates. */
    public Optional<CompoundTag> stockBlockEntityAt(BlockPos position){
        var index=stockBlockEntityRows();
        if(index.owns(position))return Optional.ofNullable(index.at(position));
        if(root.children().get("block_entities") instanceof ListTag list)
            for(Tag raw:list.elements())
                if(raw instanceof CompoundTag row&&matchesBlockEntity(row,position))return Optional.of(row);
        return Optional.empty();
    }

    /** Existing exact unique-row guard; duplicates never use the fast index. */
    public boolean stockUniqueBlockEntity(BlockPos position,CompoundTag expected){
        var index=stockBlockEntityRows();
        if(index.owns(position)){
            var actual=index.at(position);return actual!=null&&actual.equals(expected);
        }
        if(!(root.children().get("block_entities") instanceof ListTag list))return false;
        int count=0;
        for(Tag raw:list.elements())
            if(raw instanceof CompoundTag row&&matchesBlockEntity(row,position))
                if(++count!=1||!row.equals(expected))return false;
        return count==1;
    }

    private static boolean matchesBlockEntity(CompoundTag row,BlockPos pos){
        var fields=row.children();
        return fields.get("x") instanceof IntTag x&&x.value()==pos.x()
                &&fields.get("y") instanceof IntTag y&&y.value()==pos.y()
                &&fields.get("z") instanceof IntTag z&&z.value()==pos.z();
    }

    private ChunkNbtDocument(String name, CompoundTag root) {
        this(name,root,root.children().get("DataVersion") instanceof IntTag version?version.value():-1);
    }
    private ChunkNbtDocument(String name,CompoundTag root,int sourceDataVersion) {
        this.name = name;
        this.root = root;
        this.sourceDataVersion=sourceDataVersion;
    }

    int sourceDataVersion(){return sourceDataVersion;}

    public static ChunkNbtDocument read(byte[] bytes) throws IOException {
        Named named = NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS);
        if (!(named.tag() instanceof CompoundTag root)) throw new IOException("Anvil chunk root is not a compound");
        return new ChunkNbtDocument(named.name(), root);
    }

    /** Map-only root prefix: a complete NBT tag may precede a truncated compression trailer. */
    static ChunkNbtDocument readMapPrefix(byte[] bytes)throws IOException {
        var limits=new NbtCodec.Limits(64,1_048_576,32<<20,32<<20);
        Named named=NbtCodec.readNamedPrefix(new calcite.wire.PacketReader(bytes),limits,256L<<20);
        if(!(named.tag() instanceof CompoundTag root))throw new IOException("Anvil chunk root is not a compound");
        return new ChunkNbtDocument(named.name(),root);
    }

    public static ChunkNbtDocument createFull(ChunkPos pos, int minSection) {
        var fields = new LinkedHashMap<String, Tag>();
        var emptyList = new ListTag(0, List.of());
        var emptyCompound = new CompoundTag(Map.of());
        // The pinned vanilla HashMap order is specified by upstream's join_chunk_sections writer.
        fields.put("zPos", new IntTag(pos.z()));
        fields.put("block_entities", emptyList);
        fields.put("yPos", new IntTag(minSection));
        fields.put("LastUpdate", new LongTag(0));
        fields.put("structures", emptyCompound);
        fields.put("InhabitedTime", new LongTag(0));
        fields.put("xPos", new IntTag(pos.x()));
        fields.put("Heightmaps", emptyCompound);
        fields.put("sections", emptyList);
        fields.put("block_ticks", emptyList);
        fields.put("PostProcessing", emptyList);
        fields.put("DataVersion", new IntTag(DATA_VERSION_26_4_1));
        fields.put("fluid_ticks", emptyList);
        fields.put("status", new StringTag("minecraft:full"));
        return new ChunkNbtDocument("", new CompoundTag(fields));
    }

    /** Native started_data: an actual starts-stage proto, not a FULL terrain stub.
     * Every section carries the generator's empty air/plains container; no light or heightmap. */
    public static ChunkNbtDocument createStructureStarts(ChunkPos pos,int minSection,int count,CompoundTag structures){
        if(count<=0||count>254||minSection<Byte.MIN_VALUE||minSection+count-1>Byte.MAX_VALUE)
            throw new IllegalArgumentException("invalid proto section range");
        var registry=VanillaWorldRegistries.v26_4_1();
        var blocks=registry.blockStates();var biomes=registry.biomes();
        var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),blocks.decode(new StringTag("minecraft:air")));
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomes.size(),biomes.decode(new StringTag("minecraft:plains")));
        var sections=new ArrayList<Tag>();var post=new ArrayList<Tag>();
        for(int y=minSection;y<minSection+count;y++){
            sections.add(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,air)
                    .withPalette(RuntimePalette.Kind.BIOMES,biomes,plains).tag());
            post.add(new ListTag(0,List.of()));
        }
        // Same root insertion order as native ChunkData.write; JavaHashMap iteration
        // gives the ordering for these ordinary non-full tags.
        var root=new java.util.HashMap<String,Tag>();
        root.put("DataVersion",new IntTag(DATA_VERSION_26_4_1));
        root.put("xPos",new IntTag(pos.x()));root.put("yPos",new IntTag(minSection));root.put("zPos",new IntTag(pos.z()));
        root.put("LastUpdate",new LongTag(0));root.put("InhabitedTime",new LongTag(0));
        root.put("status",new StringTag("minecraft:structure_starts"));
        root.put("sections",new ListTag(10,sections));root.put("block_entities",new ListTag(0,List.of()));
        root.put("entities",new ListTag(0,List.of()));root.put("block_ticks",new ListTag(0,List.of()));root.put("fluid_ticks",new ListTag(0,List.of()));
        root.put("PostProcessing",new ListTag(9,post));root.put("Heightmaps",new CompoundTag(Map.of()));
        root.put("structures",Objects.requireNonNull(structures));
        return new ChunkNbtDocument("",new CompoundTag(root));
    }

    String rootName() { return name; }
    public CompoundTag tag() { return root; }
    /** The parsed stock InhabitedTime value, without rewriting its saved tag. */
    public long inhabitedTime(){return ChunkSidecarNbt.longValue(root.children().get("InhabitedTime"),0L);}
    /**
     * Native current stock FULL parse reads isLightOn through NumericTag.byteValue
     * (not Codec.BOOL), then stores Byte 1 only where light is correct. Detach
     * this field alone; the physical owner retains the original CAS witness.
     * No claim is made that a false or absent flag has already been relit.
     */
    ChunkNbtDocument canonicalStockLightFlag(){
        if(!new IntTag(DATA_VERSION_26_4_1).equals(root.children().get("DataVersion"))||
                status().filter(s->s.equals("minecraft:full")||s.equals("full")).isEmpty())return this;
        var flag=root.children().get("isLightOn");
        if(flag==null||flag instanceof NbtCodec.ByteTag b&&b.value()==1)return this;
        var fields=new LinkedHashMap<>(root.children());
        if(ChunkNbtSnapshot.nbtByte(flag)==0)fields.remove("isLightOn");
        else fields.put("isLightOn",new NbtCodec.ByteTag((byte)1));
        return withTag(new CompoundTag(fields));
    }

    /**
     * Existing stock FULL section identity, as read_section's byte_or reads
     * an explicit numeric Y. Keep this local to a known dimension and its
     * lighting halo; do not guess missing/nonnumeric/nonfinite identities.
     * Feed decoding still rejects every duplicate after conversion, bad
     * palette or malformed light array. Strict section/new-save APIs remain
     * unchanged, and no other section fields or order are reinterpreted.
     */
    ChunkNbtDocument canonicalStockSectionY(int minSection,int count){
        if(!new IntTag(DATA_VERSION_26_4_1).equals(root.children().get("DataVersion"))||
                status().filter(s->s.equals("minecraft:full")||s.equals("full")).isEmpty()||
                !(root.children().get("sections") instanceof ListTag rows)||rows.elementType()!=10)
            return this;
        List<Tag> updated=null;
        for(int i=0;i<rows.elements().size();i++){
            if(!(rows.elements().get(i) instanceof CompoundTag section))return this;
            var raw=section.children().get("Y");
            if(raw instanceof NbtCodec.ByteTag)continue;
            var number=ChunkSidecarNbt.number(raw);
            if(number==null||!Double.isFinite(number.doubleValue()))return this;
            byte y=ChunkNbtSnapshot.nbtByte(raw);
            if(y<minSection-1||y>minSection+count)return this;
            if(updated==null)updated=new ArrayList<>(rows.elements());
            var fields=new LinkedHashMap<>(section.children());
            fields.put("Y",new NbtCodec.ByteTag(y));
            updated.set(i,new CompoundTag(fields));
        }
        if(updated==null)return this;
        var fields=new LinkedHashMap<>(root.children());
        fields.put("sections",new ListTag(10,updated));
        return withTag(new CompoundTag(fields));
    }

    /**
     * Native read_section's light() treats a non-byte-array light tag as
     * absent, but refuses a byte array of the wrong size. Restrict this
     * detached recovery to a current existing stock FULL still awaiting
     * real lighting: a saved true flag is never made trustworthy here.
     * Keep all valid layer bytes/extension fields and raw physical CAS.
     */
    ChunkNbtDocument canonicalStockUnlitLightTags(int minSection,int count){
        var flag=root.children().get("isLightOn");
        if(flag!=null&&!(flag instanceof NbtCodec.ByteTag b&&b.value()==0)||
                !new IntTag(DATA_VERSION_26_4_1).equals(root.children().get("DataVersion"))||
                status().filter(s->s.equals("minecraft:full")||s.equals("full")).isEmpty()||
                !new IntTag(minSection).equals(root.children().get("yPos"))||
                !(root.children().get("sections") instanceof ListTag rows)||rows.elementType()!=10)
            return this;
        List<Tag> updated=null;
        for(int i=0;i<rows.elements().size();i++){
            if(!(rows.elements().get(i) instanceof CompoundTag row)||
                    !(row.children().get("Y") instanceof NbtCodec.ByteTag y)||
                    y.value()<minSection-1||y.value()>minSection+count)return this;
            var block=row.children().get("BlockLight");
            var sky=row.children().get("SkyLight");
            boolean dropBlock=block!=null&&!(block instanceof NbtCodec.ByteArrayTag);
            boolean dropSky=sky!=null&&!(sky instanceof NbtCodec.ByteArrayTag);
            if(dropBlock||dropSky){
                if(updated==null)updated=new ArrayList<>(rows.elements());
                var fields=new LinkedHashMap<>(row.children());
                if(dropBlock)fields.remove("BlockLight");
                if(dropSky)fields.remove("SkyLight");
                updated.set(i,new CompoundTag(fields));
            }
        }
        if(updated==null)return this;
        // Do not let a recovery of one field hide structural corruption
        // in any sibling light array (including halo and no-sky layers).
        // Only pay for array access in this rare recovery case.
        for(var raw:rows.elements()){
            var row=(CompoundTag)raw;
            if(row.children().get("BlockLight") instanceof NbtCodec.ByteArrayTag b&&b.value().length!=NibbleLayer.BYTE_SIZE||
                    row.children().get("SkyLight") instanceof NbtCodec.ByteArrayTag sky&&sky.value().length!=NibbleLayer.BYTE_SIZE)
                return this;
        }
        var fields=new LinkedHashMap<>(root.children());
        fields.put("sections",new ListTag(10,updated));
        return withTag(new CompoundTag(fields));
    }

    /** A detached field stage with the source version retained in the document. */
    public record HistoricalFields(ChunkNbtDocument document,int sourceVersion,int throughVersion) {}

    /**
     * Apply selected historical entity and block-entity fields. This leaves the chunk layout,
     * terrain and DataVersion unchanged and does not produce a fully upgraded chunk.
     * Saves older than 1343 can use the selected early fields through 1343.
     */
    public HistoricalFields historicalFieldsThrough(int throughVersion) {
        int version = ChunkSidecarNbt.version(root,-1);
        var stage = HistoricalEraPipeline.chunkFields(root,version,throughVersion);
        return new HistoricalFields(withTag(stage.data()),stage.sourceVersion(),stage.throughVersion());
    }

    /** A detached chunk-layout stage. Nested entity and item migrations remain separate. */
    public record HistoricalChunkFields(ChunkNbtDocument document,int sourceVersion,int throughVersion) {}

    /** Apply the selected 1343–1519 chunk-layout stages while retaining DataVersion. */
    public HistoricalChunkFields historicalFlatteningFieldsThrough(int throughVersion) {
        int version = ChunkSidecarNbt.version(root,-1);
        CompoundTag data = HistoricalFlatteningChunk.upgrade(root,version,throughVersion);
        return new HistoricalChunkFields(withTag(data),version,throughVersion);
    }

    /** Apply selected chunk-layout stages, retaining the source DataVersion. */
    public HistoricalChunkFields historicalChunkFieldsThrough(int throughVersion,String dimension) {
        return historicalChunkFieldsThrough(throughVersion,dimension,null);
    }

    /** Supply the saved generator name for 2832 blending and below-zero retrogen. */
    public HistoricalChunkFields historicalChunkFieldsThrough(int throughVersion,String dimension,String generator) {
        int version = ChunkSidecarNbt.version(root,-1);
        CompoundTag data = HistoricalChunkStages.upgrade(root,version,throughVersion,dimension,generator);
        return new HistoricalChunkFields(withTag(data),version,throughVersion);
    }
    /** Apply the selected typed fields, items and chunk layout, retaining the original DataVersion. */
    public HistoricalChunkFields historicalChunkWithItemsThrough(int throughVersion,String dimension,String generator) {
        int version = ChunkSidecarNbt.version(root,-1);
        var stage = HistoricalEraPipeline.chunkWithItems(root,version,throughVersion,dimension,generator);
        return new HistoricalChunkFields(withTag(stage.data()),stage.sourceVersion(),stage.throughVersion());
    }

    public byte[] bytes() throws IOException { return StockPaletteSaveTables.write(new Named(name, root)); }
    public Optional<String> status() {
        return root.children().get("status") instanceof StringTag tag ? Optional.of(tag.value()) : Optional.empty();
    }
    public ChunkPos position() {
        if (root.children().get("xPos") instanceof IntTag x && root.children().get("zPos") instanceof IntTag z)
            return new ChunkPos(x.value(), z.value());
        throw new IllegalArgumentException("chunk xPos and zPos must be ints");
    }
    public List<ChunkSectionNbt> sections() {
        Tag sections = root.children().get("sections");
        if (sections == null) return List.of();
        if (!(sections instanceof ListTag list) || (list.elementType() != 10 && !list.elements().isEmpty()))
            throw new IllegalArgumentException("chunk sections must be a list of compounds");
        var out = new ArrayList<ChunkSectionNbt>(list.elements().size());
        for (Tag value : list.elements()) out.add(new ChunkSectionNbt((CompoundTag) value));
        return List.copyOf(out);
    }

    /** Keeps the original root name when patching known fields. */
    public ChunkNbtDocument withTag(CompoundTag fields) { return new ChunkNbtDocument(name, fields,sourceDataVersion); }

    /** Replaces a unique matching section at its original position, or appends a new section. */
    public ChunkNbtDocument withSection(ChunkSectionNbt updated) {
        Objects.requireNonNull(updated, "updated section");
        var values = new ArrayList<Tag>();
        boolean found = false;
        for (ChunkSectionNbt existing : sections()) {
            if (existing.y() != updated.y()) values.add(existing.tag());
            else {
                if (found) throw new IllegalArgumentException("duplicate chunk section at y=" + updated.y());
                values.add(updated.tag());
                found = true;
            }
        }
        if (!found) values.add(updated.tag());
        var copy = new LinkedHashMap<>(root.children());
        copy.put("sections", new ListTag(10, values));
        return new ChunkNbtDocument(name, new CompoundTag(copy),sourceDataVersion);
    }

    public Optional<ChunkSectionNbt> section(int y) {
        return sections().stream().filter(section -> section.y() == y).findFirst();
    }

    public void writeTo(AnvilRegionFile region, AnvilCompression compression, int timestamp) throws IOException {
        region.write(position(), bytes(), compression, timestamp);
    }

    public static Optional<ChunkNbtDocument> readFrom(AnvilRegionFile region, ChunkPos pos) throws IOException {
        var bytes = region.read(pos);
        if (bytes.isEmpty()) return Optional.empty();
        var document = read(bytes.get());
        if (!document.position().equals(pos)) throw new IOException("chunk position does not match its Anvil slot");
        return Optional.of(document);
    }
}
