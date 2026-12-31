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
    // Native Facts.blocks_of: one immutable stock state-to-block index.
    private static final short[] BLOCK_TYPES=blockTypes();

    private static short[] blockTypes(){
        var types=new short[STATE_COUNT];
        for(int type=0;type<REGISTRY.blockTypeCount();type++){
            int from=REGISTRY.definitionAt(type).first();
            int to=type+1==REGISTRY.blockTypeCount()?STATE_COUNT:REGISTRY.definitionAt(type+1).first();
            java.util.Arrays.fill(types,from,to,(short)type);
        }
        return types;
    }
    private final int[] flags=new int[STATE_COUNT];
    private final byte[] fluid=new byte[STATE_COUNT],entity=new byte[STATE_COUNT];
    private final short[] poi=new short[STATE_COUNT];
    private final Map<?,?> tags;
    // Immutable per authenticated catalog, as native Facts.tags. The bits
    // never escape; all nested holder resolution is done before placement.
    private final Map<String,java.util.BitSet> blockTagMasks;
    private final byte[] treeDistances=new byte[STATE_COUNT];
    private final int[] distanceStride;
    private final java.util.BitSet flammable=new java.util.BitSet();

    private FeatureFacts(byte[] payload) throws IOException {
        var input=new DataInputStream(new ByteArrayInputStream(payload));
        if(input.readInt()!=0x43464631||input.readInt()!=STATE_COUNT) throw new IOException("feature facts schema mismatch");
        for(int i=0;i<STATE_COUNT;i++) {
            flags[i]=input.readInt(); fluid[i]=input.readByte(); entity[i]=input.readByte(); poi[i]=input.readShort();
        }
        tags=SurfaceAssets.map(JsonReader.parseFrame(new String(input.readAllBytes(),StandardCharsets.US_ASCII)));
        var compiled=new java.util.HashMap<String,java.util.BitSet>();
        for(Object raw:stockBlockTagDefinitions().keySet()){
            String tag=SurfaceAssets.text(raw);
            compiled.put(tag,blockMask(resolve("block","#"+tag)));
        }
        blockTagMasks=Map.copyOf(compiled);
        var keeps=Set.copyOf(resolve("block","#minecraft:prevents_nearby_leaf_decay"));
        var shapes=ClimateRouter.list(tags.get("shape_classes"));
        distanceStride=new int[REGISTRY.blockTypeCount()];
        java.util.Arrays.fill(treeDistances,(byte)-1);
        for(int type=0;type<distanceStride.length;type++) {
            var block=REGISTRY.definitionAt(type);
            int end=type+1==distanceStride.length?STATE_COUNT:REGISTRY.definitionAt(type+1).first();
            if(keeps.contains(block.name())) {
                java.util.Arrays.fill(treeDistances,block.first(),end,(byte)0);
            } else if("LeavesBlock".equals(shapes.get(type))) {
                int stride=1;
                for(int j=block.props().length-1;j>=0;j--) {
                    var prop=block.props()[j];
                    if(prop.name().equals("distance")) {
                        if(!Integer.valueOf(1).equals(prop.firstInteger())||prop.options().length!=7)
                            throw new IOException("unexpected stock leaf distance property");
                        distanceStride[type]=stride;
                        for(int i=block.first();i<end;i++)treeDistances[i]=(byte)(1+((i-block.first())/stride)%7);
                        break;
                    }
                    stride*=prop.options().length;
                }
            }
        }
        for(var block:ClimateRouter.list(tags.get("flammable"))) flammable.set(SurfaceAssets.i(block));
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
    /** Native Facts.is_a(block, "FallingBlock") over the authenticated stock
     * class catalog. Concrete powder has its own neighbor-shape override;
     * brushable blocks do not inherit FallingBlock. */
    boolean fallingBlock(int state) {
        String shape=shape(state);
        return shape.equals("FallingBlock")||shape.equals("ConcretePowderBlock");
    }
    int optionalLeafDistance(int state) { return treeDistances[state]; }
    int leafDistance(int state) {
        int value=treeDistances[state];
        return value<0?7:value;
    }
    int withLeafDistance(int state,int value) {
        int prior=treeDistances[state];
        if(prior>0&&value>=1&&value<=7)
            return state+(value-prior)*distanceStride[blockId(state)];
        return property(state,"distance",Integer.toString(value));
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
    int packedFluid(int state) { return fluid[state]&255; }
    int fluid(int state) { return (fluid[state]>>>4)&7; }
    int fluidAmount(int state) { return fluid[state]&15; }
    boolean fluidSource(int state) { return (fluid[state]&128)!=0; }
    int poi(int state) { return poi[state]; }
    static String block(int state) { return REGISTRY.blockName(blockId(state)); }
    static int blockId(int state) { return Short.toUnsignedInt(BLOCK_TYPES[state]); }

    private static java.util.BitSet blockMask(List<String> names){
        var mask=new java.util.BitSet(REGISTRY.blockTypeCount());
        for(String name:names){
            int type=REGISTRY.blockTypeId(name);
            if(type>=0)mask.set(type);
            else SurfaceAssets.state(name); // preserve holder read rejection
        }
        return mask;
    }

    java.util.function.IntPredicate blockMatcher(Object holder){
        if(holder instanceof String id&&id.startsWith("#")){
            var mask=requiredBlockTag(id.substring(1));
            return state->mask.get(blockId(state));
        }
        var mask=blockMask(resolve("block",holder));
        return state->mask.get(blockId(state));
    }

    /** Native BlockSet's fixed stock-registry word span, copied out of
     * the tag cache: the compiled predicate owns its immutable words. */
    long[] stockBlockWords(Object holder){
        var mask=holder instanceof String id&&id.startsWith("#")
                ?requiredBlockTag(id.substring(1)):blockMask(resolve("block",holder));
        return java.util.Arrays.copyOf(mask.toLongArray(),(REGISTRY.blockTypeCount()+63)>>>6);
    }

    boolean inBlockTag(int state,String name){
        var mask=blockTagMasks.get(ClimateRouter.qualified(name));
        return mask!=null&&mask.get(blockId(state));
    }

    private java.util.BitSet requiredBlockTag(String name){
        String tag=ClimateRouter.qualified(name);
        var mask=blockTagMasks.get(tag);
        if(mask==null)throw new IllegalArgumentException("unknown or cyclic feature holder tag: "+tag);
        return mask;
    }

    boolean inRequiredBlockTag(int state,String name){
        return requiredBlockTag(name).get(blockId(state));
    }

    static int property(int state,String key,String value) {
        var b=REGISTRY.blockAt(state);
        int[] indices=b.indices(state-b.first());
        int offset=0; boolean present=false;
        for(int i=0;i<b.props().length;i++) {
            var property=b.props()[i];
            int choice=indices[i];
            if(property.name().equals(key)) {
                choice=property.index(value); present=true;
                if(choice<0) return -1;
            }
            offset=offset*property.options().length+choice;
        }
        return present?b.first()+offset:-1;
    }

    static int copyProperties(int target,int source) {
        return GeneratedStateCodec.stock().copyProperties(target,source);
    }

    List<?> biomeSteps(String biome) {
        return ClimateRouter.list(SurfaceAssets.map(tags.get("biome_features")).get(ClimateRouter.qualified(biome)));
    }

    Object findDefinition(String type,String name) {
        return SurfaceAssets.map(tags.get(type)).get(ClimateRouter.qualified(name));
    }

    /** Identity of the pinned authored configured feature, not an equal
     * inline or selected-pack definition. */
    boolean ownsStockConfiguredFeature(Object raw){
        for(Object value:SurfaceAssets.map(tags.get("feature")).values())if(value==raw)return true;
        return false;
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

    /** Original nested stock block-tag declarations, for the detached selected-pack binder.
     * Keep nested tag references rather than treating an already resolved set as a new layer. */
    Map<?,?> stockBlockTagDefinitions() { return SurfaceAssets.map(tags.get("block")); }
    Map<?,?> stockFluidTagDefinitions() { return SurfaceAssets.map(tags.get("fluid")); }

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
