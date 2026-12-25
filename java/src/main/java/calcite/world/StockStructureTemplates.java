package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipInputStream;

/** Verified stock template and processor-list data. Template NBT is decoded on demand. */
public final class StockStructureTemplates {
    private static final int BUNDLE_BYTES=64_187_408, ENTRY_LIMIT=2<<20, TOTAL_LIMIT=128<<20;
    private static final String BUNDLE_SHA="ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String INNER_SHA="806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f";
    private static final String INNER="META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String TEMPLATES="data/minecraft/structure/", PROCESSORS="data/minecraft/worldgen/processor_list/";

    // 26.4.1 Block.hasDynamicShape from world.block_facts.dynamic_shape_blocks.
    private static final Set<Integer> DYNAMIC_SHAPE=Set.of(199,745,746,747,748,749,750,751,752,753,754,
            755,756,757,758,759,760,761,892,937,1140,1247,1248,1249);

    record Block(int x,int y,int z,int state,CompoundTag data) {}
    record EntityAnchor(int x,int y,int z,double px,double py,double pz,CompoundTag data) {}
    record Template(int sizeX,int sizeY,int sizeZ,List<List<Block>> palettes,List<EntityAnchor> entityAnchors) {
        List<Block> placementPalette(int palette,FeatureFacts facts) {
            // Preserve the loader's y/x/z ordering within each original block category.
            var ordered=new ArrayList<>(palettes.get(palette));
            ordered.sort(Comparator.comparingInt(b->b.data()!=null?2:
                    facts.collisionFull(b.state())&&!DYNAMIC_SHAPE.contains(FeatureFacts.blockId(b.state()))?0:1));
            return ordered;
        }
        boolean entities() { return !entityAnchors.isEmpty(); }
    }
    private final Map<String,byte[]> raw;
    private final Map<String,Object> processors;
    // The verified resource owner is shared by independent generator workers.
    // Decoded templates contain immutable palette/anchor lists and NBT values;
    // placementPalette sorts its own copy. Publish each complete decode atomically.
    private final Map<String,Template> decoded=new java.util.concurrent.ConcurrentHashMap<>();

    private StockStructureTemplates(Map<String,byte[]> raw,Map<String,Object> processors) {
        this.raw=Map.copyOf(raw); this.processors=Map.copyOf(processors);
    }

    /** Open the pinned official bundle without extracting files. */
    public static StockStructureTemplates open(Path bundle) throws IOException {
        byte[] outer;
        try(var in=Files.newInputStream(bundle)) { outer=in.readNBytes(BUNDLE_BYTES+1); }
        if(outer.length!=BUNDLE_BYTES||!BUNDLE_SHA.equals(sha(outer))) throw new IOException("unverified stock structure bundle");
        byte[] inner=null;
        try(var zip=new ZipInputStream(new ByteArrayInputStream(outer))) {
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()) if(e.getName().equals(INNER)) {
                inner=bounded(zip,32<<20); break;
            }
        }
        if(inner==null||!INNER_SHA.equals(sha(inner))) throw new IOException("unverified nested stock structure bundle");
        var raw=new HashMap<String,byte[]>(); var processors=new HashMap<String,Object>();
        int total=0;
        try(var zip=new ZipInputStream(new ByteArrayInputStream(inner))) {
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
                    Object value=JsonReader.parseFrame(new String(bounded(zip,1<<20),StandardCharsets.UTF_8));
                    if(processors.put(key,value)!=null) throw new IOException("duplicate stock processor list");
                }
            }
        }
        if(raw.isEmpty()||processors.isEmpty()) throw new IOException("missing stock structure resources");
        return new StockStructureTemplates(raw,processors);
    }

    Object processors(String id) {
        Object value=processors.get(id);
        if(value==null) throw new UnsupportedOperationException("unknown stock processor list "+id);
        return value;
    }

    Template template(String id) {
        return decoded.computeIfAbsent(id,this::decode);
    }

    private Template decode(String id) {
        byte[] bytes=raw.get(id);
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
    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
