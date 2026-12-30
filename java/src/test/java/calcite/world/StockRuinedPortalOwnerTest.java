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

/** Actual ruined portal templates, full region weathering and physical FULL owner. */
public final class StockRuinedPortalOwnerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();

    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static FeatureRegion makeRegion(FeatureFacts facts,int cx,int cz,long seed,int profile){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                floor[z*16+x]=58+((((cx+dx)*16+x)*7+((cz+dz)*16+z)*3)&3);
            for(int y=0;y<96;y++)for(int i=0;i<256;i++)
                states[y*256+i]=y<floor[i]-1?state("stone"):y<floor[i]?((i&1)==0?state("sand"):state("gravel")):profile==2&&y<63?state("water"):FeatureRegion.AIR;
            var surface=floor.clone();if(profile==2)Arrays.fill(surface,63);
            var filled=new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(6,List.<Integer>of()));
            chunks.add(new FeatureRegion.Chunk(filled));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->profile==2?"minecraft:ocean":profile==5?"minecraft:nether_wastes":profile==0?"minecraft:jungle":"minecraft:plains",null,63,96,false);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer reference,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(reference!=null){int want=reference.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockRuinedPortalOwnerTest::canonical).toList());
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
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold portal terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(doc.tag().children().get("block_entities").equals(expected),"cold native portal block entities");
            check(((CompoundTag)((CompoundTag)doc.tag().children().get("structures")).children().get("starts")).children().get(structure.id()).equals(structure.tag()),"cold saved native piece flags");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold actual portal block");
        }
        return bytes;
    }


    private static final String[] ROT={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[] PLACEMENTS={"on_land_surface","partly_buried","on_ocean_floor","in_mountain","underground","in_nether"};
    private static ByteTag flag(boolean b){return new ByteTag((byte)(b?1:0));}
    private static StructureStarts.Box bounds(StockStructureTemplates.Template t,int x,int y,int z,int turn,int mirror){
        int[] a=StructureStarts.transform(0,0,turn,t.sizeX()/2,t.sizeZ()/2);
        int[] b=StructureStarts.transform(mirror==2?1-t.sizeX():t.sizeX()-1,mirror==1?1-t.sizeZ():t.sizeZ()-1,turn,t.sizeX()/2,t.sizeZ()/2);
        return new StructureStarts.Box(x+Math.min(a[0],b[0]),y,z+Math.min(a[1],b[1]),x+Math.max(a[0],b[0]),y+t.sizeY()-1,z+Math.max(a[1],b[1]));
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and bundle");
        var facts=FeatureFacts.open(Path.of(ff));var templates=StockStructureTemplates.open(Path.of(bundle));
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();int cases=0,rows=0;
        var folder=Files.createTempDirectory("stock-ruined-portal-owner");
        try{
            for(int i=0;i<13;i++){
                int sx=(i&1)==0?0:-17,sz=(i&1)==0?0:3,turn=i%4,mirror=(i&2)==0?0:2,profile=i%6;
                long seed=47+i;String name="minecraft:ruined_portal/"+(i<10?"portal_"+(i+1):"giant_portal_"+(i-9));
                var t=templates.template(name);int x=(sx<<4)+4,y=profile==1||profile==4?56:59,z=(sz<<4)+5;
                var box=bounds(t,x,y,z,turn,mirror);
                int cx=(box.minX()+(box.maxX()-box.minX()+1)/2)>>4,cz=(box.minZ()+(box.maxZ()-box.minZ()+1)/2)>>4;
                var data=Map.<String,Tag>of("TPX",new IntTag(x),"TPY",new IntTag(y),"TPZ",new IntTag(z),"Template",new StringTag(name),
                        "Rotation",new StringTag(ROT[turn]),"Mirror",new StringTag(mirror==0?"NONE":"FRONT_BACK"),"VerticalPlacement",new StringTag(PLACEMENTS[profile]),
                        "Properties",new CompoundTag(Map.of("cold",flag(i%3==1),"mossiness",new FloatTag(.8f),"air_pocket",flag((i&1)==0),
                            "overgrown",flag(profile==0||profile==1),"vines",flag(profile==0),"replace_with_blackstone",flag(profile==5))));
                for(boolean stale:new boolean[]{false,true}){
                    var initial=stale?new StructureStarts.Box((cx<<4)+14,box.minY()-2,box.minZ(),(cx<<4)+14+box.maxX()-box.minX(),box.maxY()-2,box.maxZ()):box;
                    var piece=new StructureStarts.Piece("minecraft:rupo",initial,-1,0,data);
                    var center=new ChunkPos(cx,cz);var r=makeRegion(facts,cx,cz,seed,profile);var random=WorldgenRandom.xoroshiro(27+i);
                    var got=new RuinedPortalPlacement(templates,facts,r,cx,cz).place(piece,random);
                    String label=name+"/"+turn+"/"+profile+"/"+stale;
                    compareTag(ref,transcript,got.tag(),label+" native saved piece");
                    int mismatches=0;
                    for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                        var c=r.chunk((cx+dx)<<4,(cz+dz)<<4);
                        for(int at=0;at<c.blocks.length;at++){
                            int n=c.blocks[at];word(transcript,n);
                            if(ref!=null){
                                int want=ref.getInt();
                                if(want!=n&&mismatches++<20)System.err.printf("%s block %d %d/%d,%d,%d want %d %s got %d %s%n",label,dx,dz,at&15,at>>8,(at>>4)&15,want,FeatureFacts.block(want),n,FeatureFacts.block(n));
                            }
                        }
                        for(var ticks:List.of(c.blocksScheduled,c.fluidsScheduled)){
                            compare(ref,transcript,ticks.size(),label+" ticks");
                            for(var tick:ticks.values())for(int value:new int[]{tick.kind(),tick.pos().x(),tick.pos().y(),tick.pos().z(),tick.priority()})compare(ref,transcript,value,label+" tick");
                        }
                        for(var marked:c.post){
                            compare(ref,transcript,marked.size(),label+" marks");
                            for(int m:marked)compare(ref,transcript,m,label+" mark");
                        }
                        var tags=FeatureRegion.blockEntityTags(c);rows+=tags.size();
                        var list=new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags));
                        compareTag(ref,transcript,list,label+" saved block entities");
                        compare(ref,transcript,c.entities.size(),label+" entities");check(c.entities.isEmpty(),"not a mob owner");
                    }
                    check(mismatches==0,label+" block divergences: "+mismatches);
                    compare(ref,transcript,random.nextInt(),label+" native placer RNG");compare(ref,transcript,r.regionRandom().nextInt(),label+" native region RNG");
                    var c=r.chunk(cx<<4,cz<<4);
                    var tags=FeatureRegion.blockEntityTags(c);var list=new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags));
                    var start=new StructureStarts.Start("minecraft:ruined_portal",sx,sz,List.of(got));
                    byte[] body=cold(r,center,seed,folder,list,start);word(disk,body.length);disk.write(body);
                    cases++;
                }
                // A stale retained box reaches this neighboring region, but
                // native template_piece does not admit its old center.
                var staleNeighbor=new StructureStarts.Box(((cx+1)<<4),box.minY(),cz<<4,((cx+1)<<4)+4,box.maxY(),(cz<<4)+4);
                var wrong=new StructureStarts.Piece("minecraft:rupo",staleNeighbor,-1,0,data);
                var rejected=makeRegion(facts,cx+1,cz,seed,profile);
                var untouched=rejected.chunk((cx+1)<<4,cz<<4).blocks.clone();
                var control=makeRegion(facts,cx+1,cz,seed,profile);
                var random=WorldgenRandom.xoroshiro(27+i);
                var unchanged=new RuinedPortalPlacement(templates,facts,rejected,cx+1,cz).place(wrong,random);
                check(unchanged==wrong&&Arrays.equals(untouched,rejected.chunk((cx+1)<<4,cz<<4).blocks)
                        &&random.nextInt()==WorldgenRandom.xoroshiro(27+i).nextInt()
                        &&rejected.regionRandom().nextInt()==control.regionRandom().nextInt(),"wrong region does not admit stale portal center");
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        check(cases==26&&rows==26&&transcript.size()==23065816&&digest(transcript.toByteArray()).equals(
                "864eab9feea62d57a8521f0ad527525b60214e2df5811a6d26f1e6cd2c0ed8dc"),"native stock portal transcript");
        System.out.printf("%d placements, %d BEs, %d bytes sha256 %s; %d cold bytes sha256 %s%n",
                cases,rows,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
