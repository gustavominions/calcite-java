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

/** Stock scattered temples and pyramids, postProcess, archaeology afterPlace and saved controls. */
public final class StockScatteredStructureOwnerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();

    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static FeatureRegion makeRegion(FeatureFacts facts,int cx,int cz,long seed,boolean pyramid){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                floor[z*16+x]=64+((((cx+dx)*16+x)*7+((cz+dz)*16+z)*3)&7);
            for(int y=0;y<96;y++)for(int i=0;i<256;i++)
                states[y*256+i]=y<floor[i]-1?state("stone"):y<floor[i]?state("sand"):FeatureRegion.AIR;
            var filled=new NoiseTerrain.Chunk(LEVEL,states,floor,floor.clone(),Collections.nCopies(6,List.<Integer>of()));
            chunks.add(new FeatureRegion.Chunk(filled));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->pyramid?"minecraft:desert":"minecraft:jungle",null,63,96,false);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer reference,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(reference!=null){int want=reference.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockScatteredStructureOwnerTest::canonical).toList());
        return tag;
    }
    private static byte[] compareTag(ByteBuffer reference,ByteArrayOutputStream out,Tag actual,String label)throws Exception{
        byte[] payload=NbtCodec.writeNetwork(canonical(actual));
        if(reference!=null){
            byte[] nativeBytes=new byte[reference.getInt()];reference.get(nativeBytes);
            var nativeTag=NbtCodec.readNetwork(nativeBytes);
            if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeTag))))
                throw new AssertionError(label+" expected "+nativeTag+" got "+actual);
        }
        word(out,payload.length);out.write(payload);return payload;
    }
    private static StructureStarts.Piece initial(int sx,int sz,boolean pyramid,int turn){
        int w=pyramid?21:12,d=pyramid?21:15,h=pyramid?15:10;
        var data=new HashMap<String,Tag>();
        data.put("Width",new IntTag(w));data.put("Height",new IntTag(h));data.put("Depth",new IntTag(d));data.put("HPos",new IntTag(-1));
        for(String key:pyramid?List.of("hasPlacedChest0","hasPlacedChest1","hasPlacedChest2","hasPlacedChest3"):
                List.of("placedMainChest","placedHiddenChest","placedTrap1","placedTrap2"))
            data.put(key,new ByteTag((byte)0));
        return new StructureStarts.Piece(pyramid?"minecraft:tedp":"minecraft:tejp",new StructureStarts.Box(sx<<4,64,sz<<4,
            (sx<<4)+(turn%2==0?w:d)-1,64+h-1,(sz<<4)+(turn%2==0?d:w)-1),turn,0,Map.copyOf(data));
    }
    private static byte[] cold(FeatureRegion r,ChunkPos pos,long seed,Path folder,ListTag expected,StructureStarts.Start structure)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,P.biomeCount(),P.plainsBiome());
        var empty=new CompoundTag(Map.of());
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(6,plains));
            var c=r.chunk(at.x()<<4,at.z()<<4);
            var d=FeatureRegion.handoffPrepared(at,c,seed,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),
                    new CompoundTag(Map.of("starts",at.equals(pos)?new CompoundTag(Map.of(structure.id(),structure.tag())):empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(pos,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        byte[] bytes=saved.bytes();
        try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
            saved.writeTo(mca,AnvilCompression.DEFLATE,123);
        }
        try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold scattered terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(doc.tag().children().get("block_entities").equals(expected),"cold native scattered block entities");
            check(((CompoundTag)((CompoundTag)doc.tag().children().get("structures")).children().get("starts")).children().get(structure.id()).equals(structure.tag()),"cold saved native piece flags");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold actual scattered block");
        }
        return bytes;
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");if(ff==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(ff));
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        var folder=Files.createTempDirectory("stock-scattered-owner");int cases=0,rows=0,brushables=0;
        try{
            for(long[] setup:new long[][]{{0,0,1},{-17,3,47}})for(boolean pyramid:new boolean[]{false,true})for(int turn=0;turn<4;turn++){
                int sx=(int)setup[0],sz=(int)setup[1];long seed=setup[2];
                var piece=initial(sx,sz,pyramid,turn);
                String kind=pyramid?"minecraft:desert_pyramid":"minecraft:jungle_pyramid";
                for(int cz=piece.box().minZ()>>4;cz<=piece.box().maxZ()>>4;cz++)for(int cx=piece.box().minX()>>4;cx<=piece.box().maxX()>>4;cx++){
                    var center=new ChunkPos(cx,cz);var r=makeRegion(facts,cx,cz,seed,pyramid);var placer=WorldgenRandom.xoroshiro(seed+turn*13L+cx*17L+cz*41L);
                    piece=pyramid?new DesertPyramidPlacement(r,facts,cx,cz,seed).place(piece,placer):new JungleTemplePlacement(r,facts,cx,cz).place(piece,placer);
                    String label=kind+"/"+sx+","+sz+"/"+turn+"/"+cx+","+cz;
                    compareTag(ref,transcript,piece.tag(),label+" saved piece");
                    var c=r.chunk(cx<<4,cz<<4);
                    int mismatches=0;
                    for(int i=0;i<c.blocks.length;i++){
                        int n=c.blocks[i];word(transcript,n);
                        if(ref!=null){
                            int want=ref.getInt();
                            if(want!=n){
                                if(mismatches++<20)System.err.printf("%s block %d,%d,%d want %d %s got %d %s%n",label,i&15,i>>8,(i>>4)&15,want,FeatureFacts.block(want),n,FeatureFacts.block(n));
                            }
                        }
                    }
                    check(mismatches==0,label+" block divergences: "+mismatches);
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
                    compareTag(ref,transcript,list,label+" saved block entities");
                    compare(ref,transcript,c.entities.size(),label+" entities");check(c.entities.isEmpty(),"not a mob owner");
                    compare(ref,transcript,placer.nextInt(),label+" piece RNG");compare(ref,transcript,r.regionRandom().nextInt(),label+" region RNG");
                    var start=new StructureStarts.Start(kind,sx,sz,List.of(piece));
                    byte[] body=cold(r,center,seed,folder,list,start);word(disk,body.length);disk.write(body);
                    cases++;rows+=tags.size();brushables+=(int)tags.stream().filter(t->new StringTag("minecraft:brushable_block").equals(t.children().get("id"))).count();
                }
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        check(cases==40&&rows==120&&brushables==56&&transcript.size()==3960624&&digest(transcript.toByteArray()).equals(
                "9926a5247a6afa20b7e79575070b8e50a00ab1dd6332115d4f52433ef5c2f215"),"native scattered transcript");
        System.out.printf("%d placements, %d BEs (%d brushables), %d bytes sha256 %s; %d cold bytes sha256 %s%n",
                cases,rows,brushables,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
