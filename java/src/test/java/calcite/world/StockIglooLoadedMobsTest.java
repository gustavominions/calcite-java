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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

/** Stock igloo bottom residents are loaded, not finalized. */
public final class StockIglooLoadedMobsTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static FeatureRegion region(FeatureFacts facts,int cx,int cz,long seed,int surface){
        int[] states=new int[16384],floor=new int[256],heights=new int[256];
        Arrays.fill(states,0,surface*256,SurfaceAssets.state("minecraft:stone"));
        Arrays.fill(floor,surface);Arrays.fill(heights,surface);
        var fill=new NoiseTerrain.Chunk(LEVEL,states,floor,heights,java.util.Collections.nCopies(4,List.<Integer>of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(fill)).toList();
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->"minecraft:snowy_plains",null,63,64,false);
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
        return "native order";
    }
    private static void fence(FeatureFacts facts,StockStructureTemplates.Template bottom){
        var r=region(facts,0,0,13,60);
        var control=region(facts,0,0,13,60);
        var at=new FeatureRegion.Pos(4,16,4);
        for(var anchor:bottom.entityAnchors()){
            var source=anchor.data().children();
            String id=((StringTag)source.get("id")).value();
            for(var change:List.<Map<String,Tag>>of(Map.of("Brain",new CompoundTag(Map.of())),
                    Map.of("Passengers",new ListTag(0,List.of())),Map.of("equipment",new CompoundTag(Map.of())),
                    Map.of("ConversionPlayer",new IntArrayTag(new int[4])))){
                var fields=new LinkedHashMap<>(source);fields.putAll(change);
                check(!StockStructureMobs.placeLoadedIglooMob(r,at,id,fields,4,16,4,0,0),"non-stock igloo row admitted");
            }
            var wrong=new LinkedHashMap<>(source);
            if(id.equals("minecraft:zombie_villager"))wrong.put("ConversionTime",new IntTag(40));
            else wrong.put("Offers",new CompoundTag(Map.of()));
            check(!StockStructureMobs.placeLoadedIglooMob(r,at,id,wrong,4,16,4,0,0),"unsupported conversion/offer lane");
        }
        check(r.chunk(0,0).entities.isEmpty()&&r.regionRandom().nextInt()==control.regionRandom().nextInt(),
                "refused igloo lane touched entities or region RNG");
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and verified jigsaw bundle");
        var facts=FeatureFacts.open(Path.of(ff));var templates=StockStructureTemplates.open(Path.of(bundle));
        var template=templates.template("minecraft:igloo/bottom");
        ByteBuffer reference=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var out=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        int cases=0,entities=0,physical=0,lists=0;
        var scratch=Files.createTempDirectory("stock-igloo-loaded");
        try{
            for(long[] setup:new long[][]{{0,0,1,4,60},{-17,3,47,7,56},{19,-33,93017,11,60}})for(int run=0;run<5;run++){
                int cx=(int)setup[0],cz=(int)setup[1],depth=(int)setup[3],surface=(int)setup[4];
                long seed=setup[2];int turn=run==4?2:run;
                var r=region(facts,cx,cz,seed,surface);
                var igloo=new IglooPlacement(templates,facts,r,cx,cz);
                var placer=WorldgenRandom.xoroshiro(27);
                int x=(cx<<4)+4,z=(cz<<4)+(run==2?1:4),base=87-depth*3;
                int loX=Integer.MAX_VALUE,hiX=Integer.MIN_VALUE,loZ=Integer.MAX_VALUE,hiZ=Integer.MIN_VALUE;
                for(int tx:new int[]{0,template.sizeX()-1})for(int tz:new int[]{0,template.sizeZ()-1}){
                    int[] p=StructureStarts.transform(tx,tz,turn,3,7);
                    loX=Math.min(loX,x+p[0]);hiX=Math.max(hiX,x+p[0]);
                    loZ=Math.min(loZ,z+p[1]);hiZ=Math.max(hiZ,z+p[1]);
                }
                var piece=new StructureStarts.Piece("minecraft:iglu",new StructureStarts.Box(loX,base,loZ,hiX,base+template.sizeY()-1,hiZ),
                        -1,0,Map.of("TPX",new IntTag(x),"TPY",new IntTag(base),"TPZ",new IntTag(z),
                        "Rot",new StringTag(List.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90").get(turn)),
                        "Template",new StringTag("minecraft:igloo/bottom")));
                for(int i=0;i<2;i++){
                    var placed=igloo.place(piece,placer);
                    check(placed.box().minY()==base+surface-91,"settled bottom height");
                    word(out,1);if(reference!=null)check(reference.getInt()==1,"native placement");
                }
                int rng=r.regionRandom().nextInt();word(out,rng);
                String label=cx+","+cz+"/"+run;
                if(reference!=null)check(reference.getInt()==rng,label+" native region RNG");
                int rows=0;
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var pos=new ChunkPos(cx+dx,cz+dz);var c=r.chunk(pos.x()<<4,pos.z()<<4);
                    var loaded=FeatureRegion.entityTags(pos,c);rows+=loaded.size();entities+=loaded.size();
                    var list=new ListTag(loaded.isEmpty()?0:10,new ArrayList<Tag>(loaded));
                    byte[] body=NbtCodec.writeNetwork(list);
                    if(reference!=null){
                        byte[] expected=new byte[reference.getInt()];reference.get(expected);
                        var nativeList=(ListTag)NbtCodec.readNetwork(expected);
                        if(!nativeList.equals(list))throw new AssertionError(label+" "+pos+" "+diff(nativeList,list));
                        if(!Arrays.equals(expected,body))throw new AssertionError(label+" native NBT order at "+Arrays.mismatch(expected,body));
                    }
                    word(out,body.length);out.write(body);lists++;
                    if(loaded.isEmpty())continue;
                    byte[] bytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(pos,loaded)));
                    try(var mca=AnvilRegionFile.open(scratch,pos.regionX(),pos.regionZ(),false)){
                        mca.write(pos,bytes,AnvilCompression.DEFLATE,123);
                    }
                    try(var mca=AnvilRegionFile.open(scratch,pos.regionX(),pos.regionZ(),false)){
                        byte[] cold=mca.read(pos).orElseThrow();
                        check(Arrays.equals(cold,bytes),"cold igloo sidecar bytes");
                        var named=NbtCodec.readNamed(cold,NbtCodec.DEFAULT_LIMITS);
                        check(EntityChunkData.readCurrent(pos,(CompoundTag)named.tag()).entities().equals(loaded),"cold igloo rows");
                    }
                    word(disk,bytes.length);disk.write(bytes);physical++;
                }
                check(rows==(run==4?0:4),"actual igloo residents lost or clipped");
                cases++;
            }
            if(reference!=null)check(!reference.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        fence(facts,template);
        byte[] bytes=out.toByteArray(),cold=disk.toByteArray();
        String transcript=hash(bytes),coldDigest=hash(cold);
        check(cases==15&&entities==48&&lists==135&&bytes.length==63642&&transcript.equals(
                "e560208c129d116fb830f87e7ef393f6b7f065b8394064adbfff841ed1361e51"),"native loaded igloo transcript changed");
        check(physical==12&&cold.length==62892&&coldDigest.equals(
                "6a7d5ccd381bbd70e9e0bac0f0421adfdeb71a7d8a8c154ad8b843122f1415e9"),"cold igloo sidecar changed");
        System.out.printf("%d cases, %d residents, %d lists, %d bytes sha256 %s; %d cold sidecars %d bytes sha256 %s%n",
                cases,entities,lists,bytes.length,transcript,physical,cold.length,coldDigest);
    }
}
