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
import java.util.*;

/** Native ordinary monument's complete room graph and detached generated encounters. */
public final class StockMonumentOwnerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final String BIOME="minecraft:deep_ocean";
    private static int state(String n){return SurfaceAssets.state("minecraft:"+n);}
    private static FeatureRegion region(FeatureFacts facts,int cx,int cz,long seed){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        int air=FeatureRegion.AIR,water=state("water"),stone=state("stone");
        int[] ice={state("ice"),state("packed_ice"),state("blue_ice")};
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int i=z*16+x,h=24+(((cx+dx)*16+x+(cz+dz)*16+z)&3);
                floor[i]=h;surface[i]=i%51==0?64:63;
                for(int y=0;y<LEVEL.height();y++)
                    states[y*256+i]=y<h?stone:y<63?water:y==63&&i%51==0?ice[i/51%3]:air;
            }
            chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(6,List.<Integer>of()))));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->BIOME,null,63,96,false);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer ref,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(ref!=null){int want=ref.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockMonumentOwnerTest::canonical).toList());
        return tag;
    }
    private static String mismatch(ListTag expected,ListTag actual){
        if(expected.elements().size()!=actual.elements().size())return "count "+expected.elements().size()+"/"+actual.elements().size();
        for(int i=0;i<actual.elements().size();i++){
            var a=(CompoundTag)expected.elements().get(i);var b=(CompoundTag)actual.elements().get(i);
            if(a.equals(b))continue;var keys=new TreeSet<>(a.children().keySet());keys.addAll(b.children().keySet());
            var diff=new ArrayList<String>();
            for(String k:keys)if(!Objects.equals(a.children().get(k),b.children().get(k))){
                Tag u=a.children().get(k),v=b.children().get(k);
                if(u instanceof IntArrayTag x&&v instanceof IntArrayTag y)diff.add(k+" "+Arrays.toString(x.value())+"/"+Arrays.toString(y.value()));
                else diff.add(k+" "+u+"/"+v);
            }
            return "row "+i+" "+diff;
        }
        return "native order";
    }
    private static byte[] cold(FeatureRegion r,ChunkPos pos,long seed,Path folder)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var ocean=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,P.biomeCount(),
                VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag(BIOME)));
        var empty=new CompoundTag(Map.of());
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(6,ocean));
            var c=r.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,seed,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),
                    new CompoundTag(Map.of("starts",empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(pos,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        byte[] bytes=saved.bytes();
        Path terrain=folder.resolve("region"),entities=folder.resolve("entities");Files.createDirectories(terrain);Files.createDirectories(entities);
        try(var mca=AnvilRegionFile.open(terrain,pos.regionX(),pos.regionZ(),false)){saved.writeTo(mca,AnvilCompression.DEFLATE,123);}
        try(var mca=AnvilRegionFile.open(terrain,pos.regionX(),pos.regionZ(),false)){
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold monument terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(SavedChunkTicks.WORLDGEN.read(pos,doc.tag()).equals(all.get(pos).ticks()),"cold monument scheduled ticks");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold monument block");
        }
        var residents=all.get(pos).entities();
        if(!residents.isEmpty()){
            byte[] entityBytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(pos,residents)));
            try(var mca=AnvilRegionFile.open(entities,pos.regionX(),pos.regionZ(),false)){mca.write(pos,entityBytes,AnvilCompression.DEFLATE,123);}
            try(var mca=AnvilRegionFile.open(entities,pos.regionX(),pos.regionZ(),false)){
                byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(body,entityBytes),"cold elder sidecar");
                check(EntityChunkData.readCurrent(pos,(CompoundTag)NbtCodec.readNamed(body,NbtCodec.DEFAULT_LIMITS).tag()).entities().equals(residents),"cold elder rows");
            }
        }
        return bytes;
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");if(ff==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(ff));
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        var folder=Files.createTempDirectory("stock-monument-owner");
        int columns=0,elders=0,tickRows=0;var directions=new HashSet<Integer>();
        try{
            for(long[] setup:new long[][]{{0,0,1},{-17,3,47},{19,-33,5},{-5,-9,12}}){
                int sx=(int)setup[0],sz=(int)setup[1];long seed=setup[2];
                var startRandom=WorldgenRandom.legacy(0);startRandom.setLargeFeatureSeed(seed,sx,sz);
                int dir=(startRandom.nextInt(4)+2)&3;directions.add(dir);
                compare(ref,transcript,new int[]{3,4,2,5}[dir],"native start direction");
                int minX=(sx<<4)-29,minZ=(sz<<4)-29;
                var bb=new StructureStarts.Box(minX,39,minZ,minX+57,61,minZ+57);
                var piece=new StructureStarts.Piece("minecraft:omb",bb,dir,0,Map.of());
                int residentsOfStart=0;
                for(int cz=bb.minZ()>>4;cz<=(bb.maxZ()>>4);cz++)for(int cx=bb.minX()>>4;cx<=(bb.maxX()>>4);cx++){
                    var center=new ChunkPos(cx,cz);var r=region(facts,cx,cz,seed);var placer=WorldgenRandom.xoroshiro(27);
                    var owner=new MonumentPlacement(r,cx,cz);owner.place(piece,placer);
                    var c=r.chunk(cx<<4,cz<<4);String label=seed+"/"+center;
                    for(int i=0;i<c.blocks.length;i++)compare(ref,transcript,c.blocks[i],label+" state at "+i);
                    for(var ticks:List.of(c.blocksScheduled,c.fluidsScheduled)){
                        compare(ref,transcript,ticks.size(),label+" ticks");tickRows+=ticks.size();
                        for(var t:ticks.values())for(int value:new int[]{t.kind(),t.pos().x(),t.pos().y(),t.pos().z(),t.priority()})compare(ref,transcript,value,label+" tick");
                    }
                    for(var marked:c.post){
                        compare(ref,transcript,marked.size(),label+" post");
                        for(int m:marked)compare(ref,transcript,m,label+" post");
                    }
                    int a=placer.nextInt(),b=r.regionRandom().nextInt(),ea=ref==null?a:ref.getInt(),eb=ref==null?b:ref.getInt();
                    word(transcript,a);word(transcript,b);
                    var residents=FeatureRegion.entityTags(center,c);
                    var list=new ListTag(residents.isEmpty()?0:10,new ArrayList<Tag>(residents));
                    byte[] payload=NbtCodec.writeNetwork(canonical(list));
                    if(ref!=null){
                        byte[] raw=new byte[ref.getInt()];ref.get(raw);var nativeList=(ListTag)NbtCodec.readNetwork(raw);
                        if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeList))))
                            throw new AssertionError(label+" "+mismatch(nativeList,list)+" piece RNG "+ea+"/"+a+" region "+eb+"/"+b);
                        check(ea==a&&eb==b,label+" native RNG tails");
                    }
                    word(transcript,payload.length);transcript.write(payload);
                    byte[] body=cold(r,center,seed,folder);word(disk,body.length);disk.write(body);
                    for(var resident:residents)check(new StringTag("minecraft:elder_guardian").equals(resident.children().get("id")),"only existing stock elder");
                    residentsOfStart+=residents.size();elders+=residents.size();columns++;
                }
                check(residentsOfStart==3,"whole monument's three elders");
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        check(columns==64&&elders==12&&tickRows==394&&directions.size()==4,"native whole monument coverage");
        check(transcript.size()==6309884&&digest(transcript.toByteArray()).equals(
                "2cd34ea8e4fdfe01c9d27ef51bfc72ecb975e64b4ff96da07813f88159757f93"),"native whole monument transcript");
        System.out.printf("%d columns, %d elders, %d ticks, %d bytes sha256 %s; %d cold terrain bytes sha256 %s%n",
                columns,elders,tickRows,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
