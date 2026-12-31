package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual late End feature cohort over a newer ordinary partial with
 * saved light, through the same physical ticket publication as native
 * late_data. The native comparison uses the actual admitted decorator
 * body, not a claim that the detached fixture reran the feature. */
public final class OrdinaryLateLightPhysicalTest {
    private static final Map<Integer,Integer> LAYERS=Map.of(-1,17,3,63,8,0,16,101);
    private static byte[] layer(int salt){
        var bytes=new byte[2048];if(salt!=0)for(int i=0;i<bytes.length;i++)bytes[i]=(byte)(i*29+salt);return bytes;
    }
    static ChunkNbtDocument withLight(ChunkNbtDocument doc){
        for(var entry:LAYERS.entrySet()){
            int y=entry.getKey();var section=doc.section(y).orElseGet(()->ChunkSectionNbt.create(y));
            var fields=new LinkedHashMap<>(section.tag().children());fields.put("BlockLight",new ByteArrayTag(layer(entry.getValue())));
            doc=doc.withSection(new ChunkSectionNbt(new CompoundTag(fields)));
        }
        var sorted=doc.sections().stream().sorted(Comparator.comparingInt(ChunkSectionNbt::y)).map(s->(Tag)s.tag()).toList();
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("sections",new ListTag(10,sorted));
        return doc.withTag(new CompoundTag(fields));
    }
    static void assertLight(ChunkNbtDocument doc){
        for(int y=-1;y<=16;y++){
            var section=doc.section(y).orElseThrow();var fields=section.tag().children();
            var expected=LAYERS.get(y);
            if(expected==null){if(fields.containsKey("BlockLight"))throw new AssertionError("inherited extra light "+y);}
            else if(!new ByteArrayTag(layer(expected)).equals(fields.get("BlockLight")))throw new AssertionError("lost opaque light "+y);
            if(fields.containsKey("SkyLight"))throw new AssertionError("invented sky light");
        }
    }
    static void compareNative(ChunkNbtDocument actual)throws Exception{
        try(var in=new GZIPInputStream(Objects.requireNonNull(OrdinaryLateLightPhysicalTest.class.getResourceAsStream("ordinary-late-light-native.nbt.gz")))){
            var expected=ChunkNbtDocument.read(in.readAllBytes());
            compareNative(actual,expected);
        }
    }
    static void compareNative(ChunkNbtDocument actual,ChunkNbtDocument expected){
        if(!expected.position().equals(actual.position())||!expected.status().equals(actual.status()))throw new AssertionError("native late identity");
        assertLight(expected);assertLight(actual);
        for(String key:List.of("LastUpdate","InhabitedTime","Heightmaps"))
            if(!Objects.equals(expected.tag().children().get(key),actual.tag().children().get(key)))
                throw new AssertionError("native late field "+key);
        var codec=SavedChunkTicks.stockOwner();
        if(!codec.read(actual.position(),actual.tag()).equals(codec.read(expected.position(),expected.tag()))
                ||SavedPostProcessing.hasMarks(actual)||SavedPostProcessing.hasMarks(expected))
            throw new AssertionError("native late empty pending work");
        if(!Objects.equals(expected.tag().children().get("structures"),actual.tag().children().get("structures")))
            throw new AssertionError("native late structures");
        var registry=VanillaWorldRegistries.v26_4_1();
        for(int y=0;y<16;y++){
            var a=actual.section(y).orElseThrow();var b=expected.section(y).orElseThrow();
            for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
                var ids=kind==RuntimePalette.Kind.BLOCK_STATES?registry.blockStates():registry.biomes();
                var left=a.palette(kind,ids).orElseThrow();var right=b.palette(kind,ids).orElseThrow();
                int n=4096;
                for(int i=0;i<n;i++)if(left.get(i)!=right.get(i))throw new AssertionError("native late "+kind+" "+y+" "+i);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        LateProtoDecorationTest.run(true,args.length==0?null:Path.of(args[0]));
        System.out.println("ordinary late opaque light: actual physical End feature/cohort CAS, four native light layers including bottom/top, cold MCA block/biome and heightmaps");
    }
}
