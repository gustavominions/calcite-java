package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ArrayList;
import java.util.stream.IntStream;

/** Real verified stock passive entity anchors, native RNG and cold sidecar. */
public final class StockPassiveTemplateMobsTest {
    private static final List<String> NAMES=List.of(
            "village/common/animals/cows_1","village/common/animals/sheep_1","village/common/animals/sheep_2",
            "village/common/animals/horses_1","village/common/animals/horses_2","village/common/animals/horses_3",
            "village/common/animals/horses_4","village/common/animals/horses_5","village/desert/camel_spawn",
            "pillager_outpost/feature_cage_with_allays");
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);

    private static FeatureRegion region(FeatureFacts facts,long seed,String biome){
        var fill=new NoiseTerrain.Chunk(LEVEL,new int[16384],new int[256],new int[256],
                java.util.Collections.nCopies(4,List.<Integer>of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(fill)).toList();
        return FeatureRegion.withRetainedBiomes(0,0,facts,chunks,seed,(x,y,z)->biome,null,63,64,false);
    }
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static String hash(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static String diff(ListTag a,ListTag b){
        if(a.elements().size()!=b.elements().size())return "entity count "+a.elements().size()+"/"+b.elements().size();
        for(int i=0;i<a.elements().size();i++){
            var x=(CompoundTag)a.elements().get(i);var y=(CompoundTag)b.elements().get(i);
            if(x.equals(y))continue;
            var keys=new java.util.TreeSet<>(x.children().keySet());keys.addAll(y.children().keySet());
            var d=new ArrayList<String>();
            for(String key:keys)if(!Objects.equals(x.children().get(key),y.children().get(key))){
                Tag want=x.children().get(key),got=y.children().get(key);
                if(want instanceof IntArrayTag ai&&got instanceof IntArrayTag bi)d.add(key+" "+Arrays.toString(ai.value())+" / "+Arrays.toString(bi.value()));
                else d.add(key+" "+want+" / "+got);
            }
            return x.children().get("id")+" "+d;
        }
        return "unknown";
    }
    private static void fence(FeatureFacts facts){
        var r=region(facts,13,"minecraft:plains");
        var control=region(facts,13,"minecraft:plains");
        var at=new FeatureRegion.Pos(4,16,4);
        for(String kind:List.of("cow","sheep","horse","camel","allay")){
            for(var source:List.<Map<String,Tag>>of(
                    Map.of("Brain",new StringTag("invalid")),
                    Map.of("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of("minecraft:home",new IntTag(1)))))),
                    Map.of("listener",new CompoundTag(Map.of())),
                    Map.of("Inventory",new ListTag(0,List.of())),
                    Map.of("Owner",new IntArrayTag(new int[4])),
                    Map.of("equipment",new CompoundTag(Map.of())))){
                check(!StockStructureMobs.placeSavedStockMob(r,at,"minecraft:"+kind,source,4,16,4,0,0,false),
                        "non-stock passive saved shape admitted");
            }
        }
        check(r.chunk(0,0).entities.isEmpty()&&r.regionRandom().nextInt()==control.regionRandom().nextInt(),
                "refused passive lane consumed an entity or RNG");
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and verified server jar");
        var facts=FeatureFacts.open(Path.of(ff));
        fence(facts);
        var templates=StockStructureTemplates.open(Path.of(bundle));
        ByteBuffer nativeBytes=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var out=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        int cases=0,entities=0,binary=0,physical=0,raw=0;
        var temp=Files.createTempDirectory("stock-passive-mobs");
        try{
            for(String biome:List.of("plains","desert","snowy_plains"))for(long seed:new long[]{1,47,93017})for(int turn=0;turn<4;turn++){
                var r=region(facts,seed,"minecraft:"+biome);
                var placement=new StructureTemplatePlacement(templates,facts,r,0,0);
                var placer=WorldgenRandom.xoroshiro(27);
                for(String name:NAMES){
                    var t=templates.template("minecraft:"+name);
                    check(!t.entityAnchors().isEmpty(),"stock entity anchor absent");
                    var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:single_pool_element"),
                            "projection",new StringTag("rigid"),"location",new StringTag("minecraft:"+name),
                            "processors",new StringTag("minecraft:empty")));
                    String rotation=List.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90").get(turn);
                    var piece=new StructureStarts.Piece("minecraft:jigsaw",new StructureStarts.Box(0,0,0,15,63,15),
                            -1,0,Map.of("PosX",new IntTag(8),"PosY",new IntTag(16),"PosZ",new IntTag(8),
                            "rotation",new StringTag(rotation),"pool_element",element));
                    placement.place(piece,placer,new FeatureRegion.Pos(8,16,8));
                    word(out,1);
                    if(nativeBytes!=null)check(nativeBytes.getInt()==1,"native placement failed");
                }
                int next=r.regionRandom().nextInt();
                word(out,next);
                String where=biome+"/"+seed+"/"+turn;
                if(nativeBytes!=null){
                    int expected=nativeBytes.getInt();check(expected==next,where+" next RNG "+expected+" / "+next);
                }
                for(int cz=-1;cz<=1;cz++)for(int cx=-1;cx<=1;cx++){
                    var cp=new ChunkPos(cx,cz);var c=r.chunk(cx<<4,cz<<4);
                    var tags=FeatureRegion.entityTags(cp,c);entities+=tags.size();
                    var list=new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags));
                    byte[] body=NbtCodec.writeNetwork(list);
                    if(nativeBytes!=null){
                        byte[] reference=new byte[nativeBytes.getInt()];nativeBytes.get(reference);
                        var expected=(ListTag)NbtCodec.readNetwork(reference);
                        check(expected.equals(list),where+" chunk "+cp+" "+diff(expected,list));
                        check(Arrays.equals(reference,body),where+" chunk "+cp+" native NBT byte order");
                        binary++;
                    }
                    word(out,body.length);out.write(body);raw++;
                    if(tags.isEmpty())continue;
                    byte[] bytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(cp,tags)));
                    int rx=Math.floorDiv(cx,32),rz=Math.floorDiv(cz,32);
                    try(var mca=AnvilRegionFile.open(temp,rx,rz,false)){mca.write(cp,bytes,AnvilCompression.DEFLATE,123);}
                    try(var mca=AnvilRegionFile.open(temp,rx,rz,false)){
                        byte[] saved=mca.read(cp).orElseThrow();check(Arrays.equals(saved,bytes),"cold sidecar bytes differ");
                        var named=NbtCodec.readNamed(saved,NbtCodec.DEFAULT_LIMITS);
                        check(EntityChunkData.readCurrent(cp,(CompoundTag)named.tag()).entities().equals(tags),"cold entities differ");
                    }
                    word(disk,bytes.length);disk.write(bytes);physical++;
                }
                cases++;
            }
            if(nativeBytes!=null)check(!nativeBytes.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        byte[] bytes=out.toByteArray(),sidecar=disk.toByteArray();
        String transcript=hash(bytes),cold=hash(sidecar);
        check(cases==36&&entities==576&&raw==324&&bytes.length==555420&&transcript.equals(
                "9f8b91eda642900806e7a3426aaac2e6ad6f67f6b0822f8ad7b910c0ce1d8778"),"pinned native passive transcript changed");
        check(physical==36&&sidecar.length==552936&&cold.equals(
                "c5e081127ac41893e3ec0d0af0be424cc8f07a88a199dedc43dd42cfc9dd3f90"),"cold passive sidecars changed");
        System.out.printf("%d cases, %d entities, %d lists (%d raw native matches), %d bytes %s; %d cold sidecars %d bytes sha256 %s%n",
                cases,entities,raw,binary,bytes.length,transcript,physical,sidecar.length,cold);
    }
}
