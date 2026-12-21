package calcite.world;

import calcite.data.JsonReader;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Versioned local static predicates and registry holder tags for detached features. */
final class FeatureFacts {
    private static final String FILE_SHA="7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4";
    private static final String PAYLOAD_SHA="53a645d5c8147f9e74b8c0c705148348831f7354616b36d190211a4f69a83da5";
    private static final int LIMIT=1024*1024,STATE_COUNT=37840;
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private static final int[] STATE_BLOCKS=stateBlocks();

    private static int[] stateBlocks() {
        int[] result=new int[STATE_COUNT];
        for(int i=0;i<REGISTRY.blockTypeCount();i++) {
            int start=REGISTRY.definitionAt(i).first();
            int end=i+1<REGISTRY.blockTypeCount()?REGISTRY.definitionAt(i+1).first():STATE_COUNT;
            java.util.Arrays.fill(result,start,end,i);
        }
        return result;
    }
    private final int[] flags=new int[STATE_COUNT];
    private final byte[] fluid=new byte[STATE_COUNT],entity=new byte[STATE_COUNT];
    private final byte[] leafDistances=new byte[STATE_COUNT];
    private final short[] poi=new short[STATE_COUNT];
    private final Map<?,?> tags;
    private final Set<String> keepsLeaves;
    private final java.util.BitSet flammable=new java.util.BitSet();
    // The registry and tag graph are immutable after loading. Expand each block tag
    // once and test state IDs directly during feature placement.
    private final java.util.concurrent.ConcurrentHashMap<String,java.util.BitSet> blockTags=new java.util.concurrent.ConcurrentHashMap<>();

    // A schedule depends on the ordered set of possible biomes, not on a chunk.
    // Retain the immutable graph for all decorators using this verified facts file.
    private final java.util.concurrent.ConcurrentHashMap<List<String>,FeatureSchedule> schedules=new java.util.concurrent.ConcurrentHashMap<>();

    FeatureSchedule schedule(List<String> biomes) {
        return schedules.computeIfAbsent(List.copyOf(biomes),key->FeatureSchedule.stock(this,key));
    }

    private FeatureFacts(byte[] payload) throws IOException {
        var input=new DataInputStream(new ByteArrayInputStream(payload));
        if(input.readInt()!=0x43464631||input.readInt()!=STATE_COUNT) throw new IOException("feature facts schema mismatch");
        for(int i=0;i<STATE_COUNT;i++) {
            flags[i]=input.readInt(); fluid[i]=input.readByte(); entity[i]=input.readByte(); poi[i]=input.readShort();
        }
        tags=SurfaceAssets.map(JsonReader.parseFrame(new String(input.readAllBytes(),StandardCharsets.US_ASCII)));
        keepsLeaves=Set.copyOf(resolve("block","#minecraft:prevents_nearby_leaf_decay"));
        for(var block:ClimateRouter.list(tags.get("flammable"))) flammable.set(SurfaceAssets.i(block));
        for(int state=0;state<STATE_COUNT;state++) leafDistances[state]=(byte)computeLeafDistance(state);
    }

    static FeatureFacts open(Path path) throws IOException {
        if(!Files.isRegularFile(path)||Files.size(path)>LIMIT) throw new IOException("not a bounded generated feature facts export");
        byte[] file,payload;
        try(var in=Files.newInputStream(path)) { file=in.readNBytes(LIMIT+1); }
        if(file.length>LIMIT||!FILE_SHA.equals(digest(file))) throw new IOException("feature facts file SHA-256 mismatch");
        try(var in=new GZIPInputStream(new ByteArrayInputStream(file))) { payload=in.readNBytes(LIMIT+1); }
        if(payload.length>LIMIT||!PAYLOAD_SHA.equals(digest(payload))) throw new IOException("feature facts content SHA-256 mismatch");
        return new FeatureFacts(payload);
    }

    boolean solid(int state) { return (flags[state]&1)!=0; }
    boolean replaceable(int state) { return (flags[state]&2)!=0; }
    boolean collisionEmpty(int state) { return (flags[state]&4)!=0; }
    boolean collisionFull(int state) { return (flags[state]&8)!=0; }
    boolean redstoneConductor(int state) { return (flags[state]&64)!=0; }
    boolean sturdy(int state,int face) { return ((flags[state]>>>(7+face))&1)!=0; }
    boolean sturdyCenter(int state,int face) { return ((flags[state]>>>(13+face))&1)!=0; }
    boolean sturdyRigid(int state,int face) { return ((flags[state]>>>(19+face))&1)!=0; }
    boolean collisionTopAny(int state) { return (flags[state]&0x80000000)!=0; }
    boolean collisionFace(int state,int face) { return ((flags[state]>>>(25+face))&1)!=0; }
    boolean canBurn(int state) {
        return flammable.get(blockId(state))&&property(state,"waterlogged","true")!=state;
    }
    boolean precipitates(String biome) { return Boolean.TRUE.equals(SurfaceAssets.map(tags.get("precipitation")).get(biome)); }
    boolean liquid(int state) { return (flags[state]&16)!=0; }
    String shape(int state) { return SurfaceAssets.text(ClimateRouter.list(tags.get("shape_classes")).get(blockId(state))); }
    int leafDistance(int state) { return leafDistances[state]; }
    private int computeLeafDistance(int state) {
        if(keepsLeaves.contains(block(state)))return 0;
        if(shape(state).equals("LeavesBlock"))
            for(int d=1;d<7;d++)if(property(state,"distance",Integer.toString(d))==state)return d;
        return 7;
    }
    String survive(int state) { return SurfaceAssets.text(ClimateRouter.list(tags.get("survive_classes")).get(blockId(state))); }
    boolean doublePlant(int state) {
        return switch(survive(state)) {
            case "DoublePlantBlock","PitcherCropBlock","SmallDripleafBlock","TallSeagrassBlock" -> true;
            default -> false;
        };
    }
    String mayPlaceOn(int state) { return SurfaceAssets.text(ClimateRouter.list(tags.get("place_on_classes")).get(blockId(state))); }
    boolean solidRender(int state) { return (entity[state]&128)!=0; }
    boolean blockEntity(int state) { return (entity[state]&1)!=0; }
    boolean occludes(int state,int face) { return (entity[state]&(2<<face))!=0; }
    int fluid(int state) { return (fluid[state]>>>4)&7; }
    int fluidAmount(int state) { return fluid[state]&15; }
    boolean fluidSource(int state) { return (fluid[state]&128)!=0; }
    int poi(int state) { return poi[state]; }
    static String block(int state) { return REGISTRY.blockAt(state).name(); }
    static int blockId(int state) {
        return STATE_BLOCKS[state];
    }

    static int property(int state,String key,String value) {
        var b=REGISTRY.blockAt(state);
        int offset=state-b.first(),stride=1;
        for(int i=b.props().length-1;i>=0;i--) {
            var property=b.props()[i];
            if(property.name().equals(key)) {
                int choice=property.index(value);
                if(choice<0) return -1;
                int current=(offset/stride)%property.options().length;
                return state+(choice-current)*stride;
            }
            stride*=property.options().length;
        }
        return -1;
    }

    static int copyProperties(int target,int source) {
        var from=REGISTRY.blockAt(source);
        var values=from.indices(source-from.first());
        for(int i=0;i<from.props().length;i++) {
            var field=from.props()[i];
            int found=property(target,field.name(),field.options()[values[i]]);
            if(found>=0) target=found;
        }
        return target;
    }

    List<?> biomeSteps(String biome) {
        return ClimateRouter.list(SurfaceAssets.map(tags.get("biome_features")).get(ClimateRouter.qualified(biome)));
    }

    Object findDefinition(String type,String name) {
        return SurfaceAssets.map(tags.get(type)).get(ClimateRouter.qualified(name));
    }

    Object definition(String type,String name) {
        var result=findDefinition(type,name);
        if(result==null) throw new IllegalArgumentException("no "+type+" named "+name);
        return result;
    }

    List<String> resolve(String registry,Object holder) {
        var canonical=new LinkedHashSet<String>();
        descend(SurfaceAssets.map(tags.get(registry)),holder,new HashSet<>(),canonical,0);
        return List.copyOf(canonical);
    }

    boolean hasTag(String registry,String name) {
        return SurfaceAssets.map(tags.get(registry)).containsKey(ClimateRouter.qualified(name));
    }

    boolean inBlockTag(int state,String name) {
        var members=blockTags.computeIfAbsent(name,key->{
            String tag=ClimateRouter.qualified(key);
            var bits=new java.util.BitSet(STATE_COUNT);
            if(!hasTag("block",tag)) return bits;
            for(String block:resolve("block","#"+tag)) {
                var definition=REGISTRY.definedBlock(block);
                if(definition==null) continue;
                int index=blockId(definition.first());
                int end=index+1<REGISTRY.blockTypeCount()?REGISTRY.definitionAt(index+1).first():STATE_COUNT;
                bits.set(definition.first(),end);
            }
            return bits;
        });
        return members.get(state);
    }

    private static void descend(Map<?,?> table,Object holder,Set<String> stack,LinkedHashSet<String> out,int depth) {
        if(depth>64||out.size()>16384) throw new IllegalArgumentException("feature holder expansion budget");
        if(holder instanceof List<?> many) {
            for(var one:many) descend(table,one,stack,out,depth+1);
        } else if(holder instanceof Map<?,?> optional) {
            Object id=optional.get("id");
            if(id instanceof String name&&name.startsWith("#")&&Boolean.FALSE.equals(optional.get("required"))
                    &&!table.containsKey(ClimateRouter.qualified(name.substring(1)))) return;
            descend(table,id,stack,out,depth+1);
        } else {
            String id=SurfaceAssets.text(holder);
            if(!id.startsWith("#")) { out.add(ClimateRouter.qualified(id)); return; }
            String tag=ClimateRouter.qualified(id.substring(1));
            if(!stack.add(tag)||!table.containsKey(tag)) throw new IllegalArgumentException("unknown or cyclic feature holder tag: "+tag);
            descend(table,table.get(tag),stack,out,depth+1);
            stack.remove(tag);
        }
    }

    private static String digest(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
