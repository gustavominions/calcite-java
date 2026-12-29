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

/** Full stock mineshaft placement, retained floor repair and falling-ceiling refusal. */
public final class StockMineshaftSupportTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final String[] CEILINGS={"stone","sand","white_concrete_powder","suspicious_sand","gravel","air"};
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static FeatureRegion makeRegion(FeatureFacts facts,int cx,int cz,long seed){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
        Arrays.fill(states,0,80*256,state("stone"));Arrays.fill(floor,80);Arrays.fill(surface,80);
        var filled=new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(6,List.<Integer>of()));
        for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(filled));
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->"minecraft:plains",null,63,96,false);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer reference,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(reference!=null){int want=reference.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockMineshaftSupportTest::canonical).toList());
        return tag;
    }
    private static void put(FeatureRegion r,int x,int y,int z,int s){check(r.set(new FeatureRegion.Pos(x,y,z),s,2),"stock cave setup");}
    private static byte flag(boolean v){return (byte)(v?1:0);}
    private static StructureStarts.Piece prepare(FeatureRegion r,int cx,int cz,int variant,int turn){
        boolean corridor=variant<6,mesa=(variant&1)!=0;
        int width=corridor?((turn&1)==0?3:10):5,depth=corridor?((turn&1)==0?10:3):5;
        int x=(cx<<4)+3,z=(cz<<4)+3,y=40;
        var bb=new StructureStarts.Box(x,y,z,x+width-1,y+(variant==7?6:2),z+depth-1);
        Map<String,Tag> fields=corridor?Map.of("MST",new IntTag(mesa?1:0),"hr",new ByteTag(flag(variant!=5)),
                "sc",new ByteTag(flag(variant==5)),"hps",new ByteTag((byte)0),"Num",new IntTag(2)):
                Map.of("MST",new IntTag(mesa?1:0),"tf",new ByteTag(flag(variant==7)),"D",new ByteTag((byte)turn));
        var p=new StructureStarts.Piece(corridor?"minecraft:mscorridor":"minecraft:mscrossing",bb,corridor?turn:-1,1,fields);
        var fr=new StructurePainter(r,cx,cz);fr.frame(p);
        for(int px=bb.minX();px<=bb.maxX();px++)for(int pz=bb.minZ();pz<=bb.maxZ();pz++)for(int py=31;py<55;py++)put(r,px,py,pz,FeatureRegion.AIR);
        int fence=state(mesa?"dark_oak_fence":"oak_fence"),planks=state(mesa?"dark_oak_planks":"oak_planks");
        if(corridor){
            int ceiling=state(CEILINGS[variant]);
            for(int dz:new int[]{2,7})for(int dx:new int[]{0,2}){
                var at=fr.pos(dx,0,dz);
                int base=(turn&1)==0&&dx==0?fence:(turn&1)!=0&&dx==0?state("iron_chain"):planks;
                put(r,at.x(),39,at.z(),base);put(r,at.x(),44,at.z(),ceiling);
            }
        }else{
            put(r,x+1,39,z+1,fence);put(r,x+3,39,z+3,state("iron_chain"));
            put(r,x+1,bb.maxY()+1,z+1,planks);put(r,x+3,bb.maxY()+1,z+3,planks);
        }
        return p;
    }
    private static byte[] cold(FeatureRegion r,ChunkPos pos,long seed,Path folder,ListTag expected)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,P.biomeCount(),P.plainsBiome());
        var empty=new CompoundTag(Map.of());
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(6,plains));
            var c=r.chunk(at.x()<<4,at.z()<<4);
            var d=FeatureRegion.handoffPrepared(at,c,seed,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),
                    new CompoundTag(Map.of("starts",empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(pos,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        byte[] bytes=saved.bytes();
        try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
            saved.writeTo(mca,AnvilCompression.DEFLATE,123);
        }
        try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold mineshaft terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(doc.tag().children().get("block_entities").equals(expected),"cold native mineshaft block entities");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold actual mineshaft block");
        }
        return bytes;
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");if(ff==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(ff));var registry=VanillaWorldRegistries.v26_4_1();
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        int count=registry.blockTypeCount(),falling=0;compare(ref,transcript,count,"native block class count");
        for(int i=0;i<count;i++){
            int s=registry.definitionAt(i).first();
            boolean fall=facts.fallingBlock(s);
            if(fall)falling++;
            compare(ref,transcript,fall?1:0,"native falling block "+registry.blockName(i));
        }
        var folder=Files.createTempDirectory("stock-mineshaft-support");int cases=0,spawners=0,rows=0;
        try{
            for(long[] setup:new long[][]{{0,0,1},{-17,3,47}})for(int variant=0;variant<8;variant++)for(int turn=0;turn<(variant<6?4:1);turn++){
                int cx=(int)setup[0],cz=(int)setup[1];long seed=setup[2];var center=new ChunkPos(cx,cz);
                var r=makeRegion(facts,cx,cz,seed);
                var piece=prepare(r,cx,cz,variant,turn);
                var placer=WorldgenRandom.xoroshiro(27);
                var owner=new MineshaftPlacement(r,facts,cx,cz);
                var updated=owner.place(piece,placer);
                String label=cx+","+cz+"/"+variant+"/"+turn;
                boolean hps=updated.extra().get("hps") instanceof ByteTag b&&b.value()!=0;
                compare(ref,transcript,hps?1:0,label+" hps");if(hps)spawners++;
                var c=r.chunk(cx<<4,cz<<4);
                for(int i=0;i<c.blocks.length;i++)compare(ref,transcript,c.blocks[i],label+" state at "+i);
                for(var ticks:List.of(c.blocksScheduled,c.fluidsScheduled)){
                    compare(ref,transcript,ticks.size(),label+" ticks");
                    for(var tick:ticks.values())for(int value:new int[]{tick.kind(),tick.pos().x(),tick.pos().y(),tick.pos().z(),tick.priority()})compare(ref,transcript,value,label+" tick");
                }
                for(var marked:c.post){
                    compare(ref,transcript,marked.size(),label+" marks");
                    for(int m:marked)compare(ref,transcript,m,label+" mark");
                }
                var tags=FeatureRegion.blockEntityTags(c);
                var list=new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags));
                byte[] payload=NbtCodec.writeNetwork(canonical(list));
                if(ref!=null){
                    byte[] nativeBytes=new byte[ref.getInt()];ref.get(nativeBytes);var nativeList=(ListTag)NbtCodec.readNetwork(nativeBytes);
                    if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeList))))
                        throw new AssertionError(label+" native BE values/order: "+nativeList+"/"+list);
                }
                word(transcript,payload.length);transcript.write(payload);
                compare(ref,transcript,c.entities.size(),label+" unrelated entities");
                check(c.entities.isEmpty(),"support fixture must not change minecart authority");
                compare(ref,transcript,placer.nextInt(),label+" piece RNG");
                compare(ref,transcript,r.regionRandom().nextInt(),label+" region RNG");
                byte[] body=cold(r,center,seed,folder,list);word(disk,body.length);disk.write(body);
                cases++;rows+=tags.size();
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        check(count==1311&&falling==23&&cases==52&&rows==40&&spawners==8,"native mineshaft support coverage");
        check(transcript.size()==5123920&&digest(transcript.toByteArray()).equals(
                "43bb35728b1717ff6df8ad88892c30ee4b97c4610658f145a29ad962b3d98383"),"native mineshaft support transcript");
        System.out.printf("%d block classes (%d falling), %d placements, %d BEs (%d spawners), %d bytes sha256 %s; %d cold bytes sha256 %s%n",
                count,falling,cases,rows,spawners,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
