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

/** Actual stock warm/cold ruins with normal detached drowned marker and native mount refusal. */
public final class StockRuinDrownedMarkerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[][] NAMES={{"warm_3"},{"warm_3"},{"warm_3"},{"warm_3"},{"warm_3"},{"warm_3"},
            {"big_warm_5"},{"brick_2","cracked_2","mossy_2"},{"warm_3"},{"warm_3"}};
    private static final int[][] POS={{0,0},{0,0},{-17,3},{0,0},{-17,3},{-17,3},{19,-33},{-5,-9},{0,0},{0,0}};
    private static final int[] ROTATIONS={0,0,1,2,3,3,1,2,0,0};
    private static final long[] SEEDS={1,2,23,30,53,1,47,12,103,324};

    private static int state(String n){return SurfaceAssets.state("minecraft:"+n);}
    private static FeatureRegion region(FeatureFacts facts,int cx,int cz,long seed,boolean cold){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        int air=FeatureRegion.AIR,stone=state("stone"),sand=state("sand"),gravel=state("gravel"),water=state("water");
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int i=z*16+x,h=39+((((cx+dx)*16+x)*7+((cz+dz)*16+z)*3)&7);
                floor[i]=h;surface[i]=63;
                for(int y=0;y<LEVEL.height();y++)
                    states[y*256+i]=y<h-1?stone:y<h?((i&1)==0?sand:gravel):y<63?water:air;
            }
            chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(6,List.<Integer>of()))));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->cold?"minecraft:cold_ocean":"minecraft:warm_ocean",null,63,96,false);
    }
    private static StructureStarts.Piece piece(StockStructureTemplates.Template t,String name,int x,int z,int turn,boolean cold,boolean large,float integrity){
        int loX=Integer.MAX_VALUE,hiX=Integer.MIN_VALUE,loZ=Integer.MAX_VALUE,hiZ=Integer.MIN_VALUE;
        for(int tx:new int[]{0,t.sizeX()-1})for(int tz:new int[]{0,t.sizeZ()-1}){
            int[] p=StructureStarts.transform(tx,tz,turn,0,0);
            loX=Math.min(loX,x+p[0]);hiX=Math.max(hiX,x+p[0]);loZ=Math.min(loZ,z+p[1]);hiZ=Math.max(hiZ,z+p[1]);
        }
        int y=90;
        return new StructureStarts.Piece("minecraft:orp",new StructureStarts.Box(loX,y,loZ,hiX,y+t.sizeY()-1,hiZ),-1,0,
                Map.of("TPX",new IntTag(x),"TPY",new IntTag(y),"TPZ",new IntTag(z),"Rot",new StringTag(TURNS[turn]),
                        "Template",new StringTag(name),"Integrity",new FloatTag(integrity),"BiomeType",new StringTag(cold?"COLD":"WARM"),"IsLarge",new ByteTag((byte)(large?1:0))));
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer ref,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(ref!=null){int want=ref.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockRuinDrownedMarkerTest::canonical).toList());
        return tag;
    }
    private static String mismatch(ListTag expected,ListTag actual){
        if(expected.elements().size()!=actual.elements().size())return "count "+expected.elements().size()+"/"+actual.elements().size();
        for(int i=0;i<actual.elements().size();i++)if(!expected.elements().get(i).equals(actual.elements().get(i)))
            return "row "+i+" "+expected.elements().get(i)+"/"+actual.elements().get(i);
        return "native byte order";
    }
    private static byte[] cold(FeatureRegion r,ChunkPos pos,long seed,Path folder,boolean cold)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var ocean=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,P.biomeCount(),VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag(cold?"minecraft:cold_ocean":"minecraft:warm_ocean")));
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
        byte[] bytes=saved.bytes();Files.createDirectories(folder.resolve("region"));Files.createDirectories(folder.resolve("entities"));
        try(var mca=AnvilRegionFile.open(folder.resolve("region"),pos.regionX(),pos.regionZ(),false)){saved.writeTo(mca,AnvilCompression.DEFLATE,123);}
        try(var mca=AnvilRegionFile.open(folder.resolve("region"),pos.regionX(),pos.regionZ(),false)){
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold ocean ruin terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(SavedChunkTicks.WORLDGEN.read(pos,doc.tag()).equals(all.get(pos).ticks()),"cold ocean ruin scheduled ticks");
            check(doc.tag().children().get("block_entities").equals(new ListTag(all.get(pos).blockEntities().isEmpty()?0:10,new ArrayList<Tag>(all.get(pos).blockEntities()))),"cold ocean ruin block entities");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold ocean ruin block");
        }
        var residents=all.get(pos).entities();
        if(!residents.isEmpty()){
            byte[] side=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(pos,residents)));
            try(var mca=AnvilRegionFile.open(folder.resolve("entities"),pos.regionX(),pos.regionZ(),false)){mca.write(pos,side,AnvilCompression.DEFLATE,123);}
            try(var mca=AnvilRegionFile.open(folder.resolve("entities"),pos.regionX(),pos.regionZ(),false)){
                byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(body,side),"cold drowned sidecar bytes");
                check(EntityChunkData.readCurrent(pos,(CompoundTag)NbtCodec.readNamed(body,NbtCodec.DEFAULT_LIMITS).tag()).entities().equals(residents),"cold drowned sidecar");
            }
        }
        return bytes;
    }
    private static void compareList(ByteBuffer ref,ByteArrayOutputStream out,ListTag actual,String label)throws Exception{
        byte[] payload=NbtCodec.writeNetwork(canonical(actual));
        if(ref!=null){byte[] raw=new byte[ref.getInt()];ref.get(raw);var nativeList=(ListTag)NbtCodec.readNetwork(raw);
            if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeList))))throw new AssertionError(label+" "+mismatch(nativeList,actual));
        }
        word(out,payload.length);out.write(payload);
    }
    private static ListTag nativeEntities(ByteBuffer ref,int layers)throws Exception{
        var body=ref.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        for(int layer=0;layer<layers;layer++){
            body.position(body.position()+6*4+24576*4);
            for(int k=0;k<2;k++){int n=body.getInt();body.position(body.position()+n*20);}
            for(int k=0;k<6;k++){int n=body.getInt();body.position(body.position()+n*4);}
            int n=body.getInt();body.position(body.position()+n);
        }
        body.getInt();body.getInt();
        byte[] nbt=new byte[body.getInt()];body.get(nbt);
        check(!body.hasRemaining(),"native frame tail");
        return (ListTag)NbtCodec.readNetwork(nbt);
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and template bundle");
        var facts=FeatureFacts.open(Path.of(ff));var templates=StockStructureTemplates.open(Path.of(bundle));
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        var folder=Files.createTempDirectory("stock-ruin-drowned");
        int index=0,columns=0,placements=0,mounts=0,drowned=0,babies=0,tridents=0,rods=0,shells=0,sidecars=0;
        try{
            for(int q=0;q<NAMES.length;q++){
                int turn=ROTATIONS[q],sx=POS[q][0],sz=POS[q][1];long seed=SEEDS[q];boolean cold=q==7,large=q==6;
                int x=(sx<<4)+14,z=(sz<<4)+13;
                String first="minecraft:underwater_ruin/"+NAMES[q][0];float integrity=large?.9f:.8f;
                var bb=piece(templates.template(first),first,x,z,turn,cold,large,integrity).box();
                for(int cz=bb.minZ()>>4;cz<=(bb.maxZ()>>4);cz++)for(int cx=bb.minX()>>4;cx<=(bb.maxX()>>4);cx++,index++){
                    boolean mounted=index==14 || q==9&&cx==1&&cz==0;ByteBuffer nativeBody=null;
                    if(ref!=null){
                        check((ref.getInt()!=0)==mounted,"native mount classification "+index);
                        int length=ref.getInt();nativeBody=ref.slice(ref.position(),length).order(ByteOrder.LITTLE_ENDIAN);
                        ref.position(ref.position()+length);
                        var nativeRows=nativeEntities(nativeBody,NAMES[q].length);
                        check(nativeRows.elements().stream().anyMatch(t->t instanceof CompoundTag c
                                &&(new StringTag("minecraft:zombie_nautilus").equals(c.children().get("id"))||c.children().containsKey("Passengers")))==mounted,
                                "native mounted row "+index);
                        if(mounted){
                            String want=q==9?"minecraft:chicken":"minecraft:zombie_nautilus";
                            check(nativeRows.elements().stream().anyMatch(t->t instanceof CompoundTag c
                                    &&new StringTag(want).equals(c.children().get("id"))),"wrong native mount");
                        }
                    }
                    word(transcript,mounted?1:0);
                    var center=new ChunkPos(cx,cz);var r=region(facts,cx,cz,seed,cold);var placer=WorldgenRandom.xoroshiro(27);
                    var owner=new OceanRuinPlacement(templates,facts,r,cx,cz,seed);
                    if(mounted){
                        // A native positive mount is outside this explicit
                        // normal-body owner. Refuse before producing any
                        // synthetic unmounted replacement or physical save.
                        try{
                            for(int layer=0;layer<NAMES[q].length;layer++){
                                String name="minecraft:underwater_ruin/"+NAMES[q][layer];float chance=layer==0?integrity:layer==1?.7f:.5f;
                                owner.place(piece(templates.template(name),name,x,z,turn,cold,large,chance),placer);
                            }
                            throw new AssertionError("native mounted drowned admitted as ordinary");
                        }catch(UnsupportedOperationException refused){
                            check("stock drowned marker requires native mount owner".equals(refused.getMessage()),"wrong mount refusal");
                            var c=r.chunk(cx<<4,cz<<4);
                            check(c.entities.isEmpty(),"mounted marker falsely materialized ordinary replacement");
                        }
                        mounts++;continue;
                    }
                    for(int layer=0;layer<NAMES[q].length;layer++){
                        String name="minecraft:underwater_ruin/"+NAMES[q][layer];float chance=layer==0?integrity:layer==1?.7f:.5f;
                        var actual=owner.place(piece(templates.template(name),name,x,z,turn,cold,large,chance),placer);
                        var box=actual.box();String label=seed+"/"+turn+"/"+center+"/"+layer;
                        for(int value:new int[]{box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ()})compare(nativeBody,transcript,value,label+" box");
                        var c=r.chunk(cx<<4,cz<<4);
                        for(int i=0;i<c.blocks.length;i++)compare(nativeBody,transcript,c.blocks[i],label+" state at "+i);
                        for(var ticks:List.of(c.blocksScheduled,c.fluidsScheduled)){
                            compare(nativeBody,transcript,ticks.size(),label+" ticks");
                            for(var t:ticks.values())for(int value:new int[]{t.kind(),t.pos().x(),t.pos().y(),t.pos().z(),t.priority()})compare(nativeBody,transcript,value,label+" tick");
                        }
                        for(var marked:c.post){
                            compare(nativeBody,transcript,marked.size(),label+" post");for(int m:marked)compare(nativeBody,transcript,m,label+" post");
                        }
                        var tags=FeatureRegion.blockEntityTags(c);
                        compareList(nativeBody,transcript,new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags)),label+" block entities");
                        placements++;
                    }
                    var c=r.chunk(cx<<4,cz<<4);int a=placer.nextInt(),b=r.regionRandom().nextInt(),ea=nativeBody==null?a:nativeBody.getInt(),eb=nativeBody==null?b:nativeBody.getInt();
                    word(transcript,a);word(transcript,b);
                    var residents=FeatureRegion.entityTags(center,c);
                    compareList(nativeBody,transcript,new ListTag(residents.isEmpty()?0:10,new ArrayList<Tag>(residents)),center+" native drowned rows RNG "+ea+"/"+a+" region "+eb+"/"+b);
                    check(ea==a&&eb==b,"native RNG tails "+center+" case="+q+" placer="+ea+"/"+a+" region="+eb+"/"+b);
                    if(nativeBody!=null)check(!nativeBody.hasRemaining(),"unconsumed native case");
                    for(var row:residents){
                        var fields=row.children();
                        check(new StringTag("minecraft:drowned").equals(fields.get("id"))&&!fields.containsKey("Passengers"),"unexpected stock detached body");
                        drowned++;
                        if(new ByteTag((byte)1).equals(fields.get("IsBaby")))babies++;
                        if(fields.get("equipment") instanceof CompoundTag eq){
                            if(eq.children().get("mainhand") instanceof CompoundTag held){
                                if(new StringTag("minecraft:trident").equals(held.children().get("id")))tridents++;
                                else if(new StringTag("minecraft:fishing_rod").equals(held.children().get("id")))rods++;
                                else throw new AssertionError("unexpected drowned mainhand");
                            }
                            if(eq.children().get("offhand") instanceof CompoundTag held){
                                check(new StringTag("minecraft:nautilus_shell").equals(held.children().get("id")),"unexpected drowned offhand");shells++;
                            }
                        }
                    }
                    if(!residents.isEmpty())sidecars++;
                    byte[] body=cold(r,center,seed,folder,cold);word(disk,body.length);disk.write(body);
                    columns++;
                }
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        check(columns==26&&placements==28&&mounts==2&&drowned==12&&babies==2&&tridents==1&&rods==1&&shells==1&&sidecars==8,
                "ordinary native owner counts");
        check(transcript.size()==2805848&&digest(transcript.toByteArray()).equals("4c6d751c5bd0ad6843c62c2bc8286a09d532c0b626eaf624b2035d2e195cdc2c"),"native generation transcript");
        check(disk.size()==386112,"physical cold terrain length");
        System.out.printf("%d native columns, %d ordinary placements, %d mounted refusals, %d drowned (%d baby,%d trident,%d rod,%d shell), %d sidecars, %d bytes sha256 %s; %d cold terrain bytes sha256 %s%n",
                columns,placements,mounts,drowned,babies,tridents,rods,shells,sidecars,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
