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
    private static final String FILE_SHA="ebc57454976877257fac3c6d8a8f59c658e2df1ef90616d5c6da234e49b9caba";
    private static final String PAYLOAD_SHA="22eaf35255a42e09276231655c54071844610cddf69ce4b514bfeba07060a812";
    private static final int LIMIT=1024*1024,STATE_COUNT=37840;
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private final int[] flags=new int[STATE_COUNT];
    private final byte[] fluid=new byte[STATE_COUNT],entity=new byte[STATE_COUNT];
    private final short[] poi=new short[STATE_COUNT];
    private final Map<?,?> tags;

    private FeatureFacts(byte[] payload) throws IOException {
        var input=new DataInputStream(new ByteArrayInputStream(payload));
        if(input.readInt()!=0x43464631||input.readInt()!=STATE_COUNT) throw new IOException("feature facts schema mismatch");
        for(int i=0;i<STATE_COUNT;i++) {
            flags[i]=input.readInt(); fluid[i]=input.readByte(); entity[i]=input.readByte(); poi[i]=input.readShort();
        }
        tags=SurfaceAssets.map(JsonReader.parseFrame(new String(input.readAllBytes(),StandardCharsets.US_ASCII)));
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
    boolean sturdy(int state,int face) { return ((flags[state]>>>(7+face))&1)!=0; }
    boolean sturdyCenter(int state,int face) { return ((flags[state]>>>(13+face))&1)!=0; }
    boolean liquid(int state) { return (flags[state]&16)!=0; }
    String survive(int state) { return SurfaceAssets.text(ClimateRouter.list(tags.get("survive_classes")).get(blockId(state))); }
    String mayPlaceOn(int state) { return SurfaceAssets.text(ClimateRouter.list(tags.get("place_on_classes")).get(blockId(state))); }
    boolean blockEntity(int state) { return entity[state]!=0; }
    int fluid(int state) { return (fluid[state]>>>4)&7; }
    int fluidAmount(int state) { return fluid[state]&15; }
    boolean fluidSource(int state) { return (fluid[state]&128)!=0; }
    int poi(int state) { return poi[state]; }
    static String block(int state) { return REGISTRY.blockAt(state).name(); }
    static int blockId(int state) {
        var b=REGISTRY.blockAt(state);
        int lo=0,hi=REGISTRY.blockTypeCount()-1;
        while(lo<=hi) {
            int m=(lo+hi)>>>1;
            var def=REGISTRY.definitionAt(m);
            if(def.first()<b.first()) lo=m+1;
            else if(def.first()>b.first()) hi=m-1;
            else return m;
        }
        throw new IllegalArgumentException("unknown pinned state");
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
        var from=REGISTRY.blockAt(source);
        var values=from.indices(source-from.first());
        for(int i=0;i<from.props().length;i++) {
            var field=from.props()[i];
            int found=property(target,field.name(),field.options()[values[i]]);
            if(found>=0) target=found;
        }
        return target;
    }

    Object definition(String type,String name) {
        var result=SurfaceAssets.map(tags.get(type)).get(ClimateRouter.qualified(name));
        if(result==null) throw new IllegalArgumentException("no "+type+" named "+name);
        return result;
    }

    List<String> resolve(String registry,Object holder) {
        var canonical=new LinkedHashSet<String>();
        descend(SurfaceAssets.map(tags.get(registry)),holder,new HashSet<>(),canonical,0);
        return List.copyOf(canonical);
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
