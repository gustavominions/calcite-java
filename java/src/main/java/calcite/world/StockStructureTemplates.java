package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Verified stock template and processor-list data. Template NBT is decoded on demand. */
public final class StockStructureTemplates {
    private static final int ENTRY_LIMIT=2<<20, TOTAL_LIMIT=128<<20;
    private static final String TEMPLATES="data/minecraft/structure/", PROCESSORS="data/minecraft/worldgen/processor_list/";
    private static final String VILLAGE_POOLS="data/minecraft/worldgen/template_pool/village/";

    // 26.4.1 Block.hasDynamicShape from world.block_facts.dynamic_shape_blocks.
    private static final Set<Integer> DYNAMIC_SHAPE=Set.of(199,745,746,747,748,749,750,751,752,753,754,
            755,756,757,758,759,760,761,892,937,1140,1247,1248,1249);

    record Block(int x,int y,int z,int state,CompoundTag data) {}
    record EntityAnchor(int x,int y,int z,double px,double py,double pz,CompoundTag data) {}
    static final class Template {
        private final int sizeX,sizeY,sizeZ;
        private final List<List<Block>> palettes;
        private final List<EntityAnchor> entityAnchors;
        // Native load_palette retains its final order, not a per-piece copy.
        // Each decoded worker-local template owns at most one immutable view per
        // stock palette; no positional, seed or generated chunk key is retained.
        private final java.util.concurrent.atomic.AtomicReferenceArray<List<Block>> ranked;
        Template(int sizeX,int sizeY,int sizeZ,List<List<Block>> palettes,List<EntityAnchor> entityAnchors){
            this.sizeX=sizeX;this.sizeY=sizeY;this.sizeZ=sizeZ;
            this.palettes=palettes;this.entityAnchors=entityAnchors;
            this.ranked=new java.util.concurrent.atomic.AtomicReferenceArray<>(palettes.size());
        }
        int sizeX(){return sizeX;}int sizeY(){return sizeY;}int sizeZ(){return sizeZ;}
        List<List<Block>> palettes(){return palettes;}List<EntityAnchor> entityAnchors(){return entityAnchors;}
        private static int rank(Block b,FeatureFacts facts){
            return b.data()!=null?2:facts.collisionFull(b.state())&&
                    !DYNAMIC_SHAPE.contains(FeatureFacts.blockId(b.state()))?0:1;
        }
        List<Block> placementPalette(int palette,FeatureFacts facts) {
            var cached=ranked.get(palette);
            if(cached!=null)return cached;
            // FeatureFacts can only be constructed from the pinned 26.4.1
            // export. Partition stable y/x/z input, preserving ties and NBT.
            var src=palettes.get(palette);int full=0,other=0,previous=0;boolean inOrder=true;
            for(var b:src){int r=rank(b,facts);if(r<previous)inOrder=false;previous=r;
                if(r==0)full++;else if(r==1)other++;}
            List<Block> result=src;
            if(!inOrder){
                var dst=new Block[src.size()];int a=0,b=full,c=full+other;
                for(var row:src)switch(rank(row,facts)){
                    case 0->dst[a++]=row;case 1->dst[b++]=row;default->dst[c++]=row;
                }
                result=java.util.Collections.unmodifiableList(java.util.Arrays.asList(dst));
            }
            if(ranked.compareAndSet(palette,null,result))return result;
            return ranked.get(palette);
        }
        /** Native Template.bounding_box for the stock non-mirrored pieces. */
        StructureStarts.Box bounds(int x,int y,int z,int rotation,int pivotX,int pivotZ) {
            int[] a=StructureStarts.transform(0,0,rotation,pivotX,pivotZ);
            int[] b=StructureStarts.transform(sizeX-1,sizeZ-1,rotation,pivotX,pivotZ);
            return new StructureStarts.Box(x+Math.min(a[0],b[0]),y,z+Math.min(a[1],b[1]),
                    x+Math.max(a[0],b[0]),y+sizeY-1,z+Math.max(a[1],b[1]));
        }
        boolean entities() { return !entityAnchors.isEmpty(); }
    }
    /** All raw compressed bytes were authenticated before this one catalog
     * was built. No byte array leaves this private object. Processor JSON
     * is recursively frozen because detached workers may read it together. */
    private record VillageBinding(String processor,String template,boolean rigid){}
    private record Catalog(Map<String,byte[]> raw,Map<String,Object> processors,Set<VillageBinding> villageBindings,
                           java.util.concurrent.ConcurrentMap<String,StockProcessorProgram> programs){}
    private final Catalog catalog;
    private final Map<String,Template> decoded=new HashMap<>();

    private enum ProcessorLane{PROVED,REFERENCE,RAW}
    private static final java.util.Set<String> PROVED_PROGRAMS=java.util.Set.of("minecraft:fossil_rot","minecraft:fossil_coal",
            "minecraft:fossil_diamonds","minecraft:trail_ruins_houses_archaeology");
    private static final Set<String> VILLAGE_PROGRAMS=Set.of("minecraft:farm_desert","minecraft:farm_plains","minecraft:farm_savanna",
            "minecraft:farm_snowy","minecraft:farm_taiga","minecraft:mossify_10_percent","minecraft:mossify_20_percent",
            "minecraft:mossify_70_percent","minecraft:street_plains","minecraft:street_savanna","minecraft:street_snowy_or_taiga");
    private final ProcessorLane processorLane;
    private StockStructureTemplates(Catalog catalog) { this(catalog,ProcessorLane.PROVED); }
    private StockStructureTemplates(Catalog catalog,ProcessorLane processorLane) { this.catalog=catalog;this.processorLane=processorLane; }
    /** Explicit stock source/reference and former scalar comparison lanes
     * over the same authenticated catalog. The direct named default has
     * only four proved lists; the village pool default needs its separate
     * authored element binding and entity-free source check. */
    StockStructureTemplates withNativeProcessorPrograms(){return new StockStructureTemplates(catalog,ProcessorLane.REFERENCE);}
    StockStructureTemplates withoutNativeProcessorPrograms(){return new StockStructureTemplates(catalog,ProcessorLane.RAW);}
    StockProcessorProgram processorProgram(String id,FeatureFacts facts,FeatureRegion region){
        if(processorLane==ProcessorLane.RAW||processorLane==ProcessorLane.PROVED&&!PROVED_PROGRAMS.contains(id)
                ||!region.stockDetachedFeatureBodies())return null;
        return compiledProcessor(id,facts);
    }
    private StockProcessorProgram compiledProcessor(String id,FeatureFacts facts){
        var value=processors(id); // exact private authenticated named map only
        return catalog.programs().computeIfAbsent(id,unused->StockProcessorProgram.compile(facts,value));
    }
    /** New default applies only to an actual authenticated ordinary
     * legacy village pool binding, not just a matching processor ID. */
    boolean villageProcessorCandidate(String id,Tag location,boolean legacy,boolean rigid,boolean water,FeatureRegion region){
        return processorLane==ProcessorLane.PROVED&&legacy&&water&&VILLAGE_PROGRAMS.contains(id)
                &&location instanceof StringTag loc&&region.stockDetachedFeatureBodies()
                &&catalog.villageBindings().contains(new VillageBinding(id,loc.value(),rigid));
    }
    StockProcessorProgram villageProcessorProgram(String id,Tag location,boolean legacy,boolean rigid,boolean water,
                                                  Template template,FeatureFacts facts,FeatureRegion region){
        if(!villageProcessorCandidate(id,location,legacy,rigid,water,region)||template==null||template.entities()
                ||decoded.get(((StringTag)location).value())!=template)return null;
        return compiledProcessor(id,facts);
    }
    private static void readVillageBindings(Object raw,Set<VillageBinding> bindings){
        var pool=SurfaceAssets.map(raw);
        for(Object row:ClimateRouter.list(pool.get("elements"))){
            var e=SurfaceAssets.map(SurfaceAssets.map(row).get("element"));
            if(!"minecraft:legacy_single_pool_element".equals(e.get("element_type"))||e.containsKey("override_liquid_settings"))continue;
            if(!(e.get("processors") instanceof String processor)||!VILLAGE_PROGRAMS.contains(processor)
                    ||!(e.get("location") instanceof String location)||!location.startsWith("minecraft:village/")||location.contains("zombie"))continue;
            Object projection=e.get("projection");
            if(!"rigid".equals(projection)&&!"terrain_matching".equals(projection))continue;
            bindings.add(new VillageBinding(processor,location,"rigid".equals(projection)));
        }
    }

    /** New mutable decoder ownership over the same immutable verified
     * catalog, without reopening a pathname or sharing decoded templates. */
    StockStructureTemplates detachedWorker(){return new StockStructureTemplates(catalog,processorLane);}
    boolean sharesCatalog(StockStructureTemplates other){return catalog==other.catalog;}
    int decodedCount(){return decoded.size();}

    private static Object frozenJson(Object value){
        if(value instanceof Map<?,?> map){
            var copy=new java.util.LinkedHashMap<String,Object>();
            for(var row:map.entrySet())copy.put((String)row.getKey(),frozenJson(row.getValue()));
            return java.util.Collections.unmodifiableMap(copy);
        }
        if(value instanceof List<?> list){
            var copy=new ArrayList<Object>(list.size());
            for(var row:list)copy.add(frozenJson(row));
            return java.util.Collections.unmodifiableList(copy);
        }
        // Strict parser scalars are immutable; null remains a JSON null.
        return value;
    }

    /** Open the pinned official bundle without extracting files. */
    public static StockStructureTemplates open(Path bundle) throws IOException {
        return open(VerifiedVanillaBundle.open(bundle));
    }

    public static StockStructureTemplates open(VerifiedVanillaBundle bundle)throws IOException{
        var raw=new HashMap<String,byte[]>(); var processors=new HashMap<String,Object>();
        var villageBindings=new java.util.HashSet<VillageBinding>();
        int total=0;
        try(var zip=bundle.worldEntries()) {
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()) {
                String path=e.getName();
                if(path.startsWith(TEMPLATES)&&path.endsWith(".nbt")) {
                    byte[] data=bounded(zip,ENTRY_LIMIT);
                    total=Math.addExact(total,data.length);
                    if(total>TOTAL_LIMIT) throw new IOException("stock structure templates exceed bound");
                    String key="minecraft:"+path.substring(TEMPLATES.length(),path.length()-4);
                    if(raw.put(key,data)!=null) throw new IOException("duplicate stock template");
                } else if(path.startsWith(PROCESSORS)&&path.endsWith(".json")) {
                    String key="minecraft:"+path.substring(PROCESSORS.length(),path.length()-5);
                    Object value=frozenJson(JsonReader.parseFrame(new String(bounded(zip,1<<20),StandardCharsets.UTF_8)));
                    if(processors.put(key,value)!=null) throw new IOException("duplicate stock processor list");
                }else if(path.startsWith(VILLAGE_POOLS)&&path.endsWith(".json")&&!path.contains("zombie")){
                    readVillageBindings(JsonReader.parseFrame(new String(bounded(zip,1<<20),StandardCharsets.UTF_8)),villageBindings);
                }
            }
        }
        if(raw.isEmpty()||processors.isEmpty()) throw new IOException("missing stock structure resources");
        return new StockStructureTemplates(new Catalog(Map.copyOf(raw),Map.copyOf(processors),Set.copyOf(villageBindings),new java.util.concurrent.ConcurrentHashMap<>()));
    }

    java.util.Set<String> stockProcessorNames(){return catalog.processors().keySet();}
    Object processors(String id) {
        Object value=catalog.processors().get(id);
        if(value==null) throw new UnsupportedOperationException("unknown stock processor list "+id);
        return value;
    }

    Template template(String id) {
        return decoded.computeIfAbsent(id,this::decode);
    }

    private Template decode(String id) {
        byte[] bytes=catalog.raw().get(id);
        if(bytes==null) throw new UnsupportedOperationException("unknown stock template "+id);
        try {
            byte[] nbt;
            try(var in=new GZIPInputStream(new ByteArrayInputStream(bytes))) { nbt=bounded(in,ENTRY_LIMIT); }
            Tag root=NbtCodec.readNamed(nbt,new Limits(32,262144,ENTRY_LIMIT,32768)).tag();
            var fields=compound(root).children();
            var size=list(fields.get("size"));
            if(size.size()!=3)throw new IllegalArgumentException("invalid template size");
            var blocks=list(fields.get("blocks"));
            var palettes=fields.containsKey("palettes")?list(fields.get("palettes")):List.of(fields.get("palette"));
            var result=new ArrayList<List<Block>>();
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();
            for(var palette:palettes) {
                var states=list(palette); var rows=new ArrayList<Block>();
                for(var entry:blocks) {
                    var data=compound(entry).children(); var pos=list(data.get("pos"));
                    int state=integer(data.get("state"));
                    if(pos.size()!=3||state<0||state>=states.size()) throw new IllegalArgumentException("invalid template block");
                    rows.add(new Block(integer(pos.get(0)),integer(pos.get(1)),integer(pos.get(2)),
                            registry.decode(states.get(state)),data.get("nbt") instanceof CompoundTag blockNbt?blockNbt:null));
                }
                rows.sort(Comparator.comparingInt(Block::y).thenComparingInt(Block::x).thenComparingInt(Block::z));
                result.add(List.copyOf(rows));
            }
            var anchors=new ArrayList<EntityAnchor>();
            if(fields.get("entities") instanceof ListTag entities) for(var entity:entities.elements()) {
                var row=compound(entity).children();
                if(!(row.get("nbt") instanceof CompoundTag data)) continue;
                var at=list(row.get("blockPos"));var point=list(row.get("pos"));
                if(at.size()!=3||point.size()!=3) throw new IllegalArgumentException("invalid template entity anchor");
                anchors.add(new EntityAnchor(integer(at.get(0)),integer(at.get(1)),integer(at.get(2)),
                        coordinate(point.get(0)),coordinate(point.get(1)),coordinate(point.get(2)),data));
            }
            return new Template(integer(size.get(0)),integer(size.get(1)),integer(size.get(2)),
                    List.copyOf(result),List.copyOf(anchors));
        } catch(IOException error) { throw new IllegalArgumentException("invalid verified template "+id,error); }
    }

    static CompoundTag compound(Tag tag) {
        if(tag instanceof CompoundTag value) return value;
        throw new IllegalArgumentException("expected structure compound");
    }
    static List<Tag> list(Tag tag) {
        if(tag instanceof ListTag value) return value.elements();
        throw new IllegalArgumentException("expected structure list");
    }
    static int integer(Tag tag) {
        if(tag instanceof IntTag value) return value.value();
        throw new IllegalArgumentException("expected structure integer");
    }
    private static double coordinate(Tag tag) {
        if(tag instanceof DoubleTag n&&Double.isFinite(n.value()))return n.value();
        throw new IllegalArgumentException("invalid template entity position");
    }
    static String string(Tag tag) {
        if(tag instanceof StringTag value) return value.value();
        throw new IllegalArgumentException("expected structure string");
    }
    private static byte[] bounded(java.io.InputStream in,int limit) throws IOException {
        byte[] bytes=in.readNBytes(limit+1);
        if(bytes.length>limit) throw new IOException("stock structure resource exceeds bound");
        return bytes;
    }
}
