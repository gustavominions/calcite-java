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

/** Actual end city ship: template processors, markers, raw and parked stock elytra frames. */
public final class StockEndCityShipTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final String BIOME="minecraft:end_highlands";
    private static int state(String n){return SurfaceAssets.state("minecraft:"+n);}
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static FeatureRegion region(FeatureFacts facts,int cx,int cz,long seed){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        int air=FeatureRegion.AIR,stone=state("end_stone");
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int i=z*16+x,h=46+(((cx+dx)*16+x+(cz+dz)*16+z)&3);
                floor[i]=surface[i]=h;
                for(int y=0;y<LEVEL.height();y++)states[y*256+i]=y<h?stone:air;
            }
            chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(6,List.<Integer>of()))));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->BIOME,null,0,96,false);
    }
    private static StructureStarts.Piece piece(StockStructureTemplates.Template t,int x,int y,int z,int turn){
        int loX=Integer.MAX_VALUE,hiX=Integer.MIN_VALUE,loZ=Integer.MAX_VALUE,hiZ=Integer.MIN_VALUE;
        for(int tx:new int[]{0,t.sizeX()-1})for(int tz:new int[]{0,t.sizeZ()-1}){
            int[] p=StructureStarts.transform(tx,tz,turn,0,0);
            loX=Math.min(loX,x+p[0]);hiX=Math.max(hiX,x+p[0]);loZ=Math.min(loZ,z+p[1]);hiZ=Math.max(hiZ,z+p[1]);
        }
        return new StructureStarts.Piece("minecraft:ecp",new StructureStarts.Box(loX,y,loZ,hiX,y+t.sizeY()-1,hiZ),-1,0,
                Map.of("TPX",new IntTag(x),"TPY",new IntTag(y),"TPZ",new IntTag(z),"Rot",new StringTag(TURNS[turn]),
                        "Template",new StringTag("ship"),"OW",new ByteTag((byte)1)));
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer ref,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(ref!=null){int want=ref.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockEndCityShipTest::canonical).toList());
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
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,P.biomeCount(),
                VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag(BIOME)));
        var empty=new CompoundTag(Map.of());
        for(var at:FeatureDependencyPlan.window(pos,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(6,biome));
            var c=r.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,seed,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),
                    new CompoundTag(Map.of("starts",empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(pos,all,false,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        byte[] bytes=saved.bytes();
        Path terrain=folder.resolve("region"),entities=folder.resolve("entities");Files.createDirectories(terrain);Files.createDirectories(entities);
        try(var mca=AnvilRegionFile.open(terrain,pos.regionX(),pos.regionZ(),false)){saved.writeTo(mca,AnvilCompression.DEFLATE,123);}
        try(var mca=AnvilRegionFile.open(terrain,pos.regionX(),pos.regionZ(),false)){
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold end city ship terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(SavedChunkTicks.WORLDGEN.read(pos,doc.tag()).equals(all.get(pos).ticks()),"cold end city ship scheduled ticks");
            check(doc.tag().children().get("block_entities").equals(new ListTag(all.get(pos).blockEntities().isEmpty()?0:10,
                    new ArrayList<Tag>(all.get(pos).blockEntities()))),"cold ship block entities");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,false));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold end city ship block");
        }
        var residents=all.get(pos).entities();
        if(!residents.isEmpty()){
            byte[] entityBytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(pos,residents)));
            try(var mca=AnvilRegionFile.open(entities,pos.regionX(),pos.regionZ(),false)){mca.write(pos,entityBytes,AnvilCompression.DEFLATE,123);}
            try(var mca=AnvilRegionFile.open(entities,pos.regionX(),pos.regionZ(),false)){
                byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(body,entityBytes),"cold ship entity sidecar");
                check(EntityChunkData.readCurrent(pos,(CompoundTag)NbtCodec.readNamed(body,NbtCodec.DEFAULT_LIMITS).tag()).entities().equals(residents),"cold ship entity rows");
            }
        }
        return bytes;
    }
    private static void compareList(ByteBuffer ref,ByteArrayOutputStream out,ListTag actual,String label)throws Exception{
        byte[] payload=NbtCodec.writeNetwork(canonical(actual));
        if(ref!=null){
            byte[] raw=new byte[ref.getInt()];ref.get(raw);var nativeList=(ListTag)NbtCodec.readNetwork(raw);
            if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeList))))
                throw new AssertionError(label+" "+mismatch(nativeList,actual));
        }
        word(out,payload.length);out.write(payload);
    }
    private static void fences(FeatureFacts facts,FeatureRegion source,ChunkPos at,CompoundTag raw){
        var anchor=(IntArrayTag)raw.children().get("block_pos");int[] xyz=anchor.value();
        var pos=new FeatureRegion.Pos(xyz[0],xyz[1],xyz[2]);
        var c=source.chunk(at.x()<<4,at.z()<<4);int before=c.entities.size();
        check(!StockTemplateEntities.parkedStockAnchor("minecraft:item_frame"),"no general item frame anchor authority");
        for(var changed:List.<Map<String,Tag>>of(
                Map.of("UUID",new IntArrayTag(new int[]{1,2,3,4})),
                Map.of("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:paper"),"count",new IntTag(1)))),
                Map.of("block_pos",new IntArrayTag(new int[]{xyz[0]+1,xyz[1],xyz[2]})),
                Map.of("CustomName",new StringTag("foreign")))){
            var fields=new LinkedHashMap<>(raw.children());fields.putAll(changed);
            try{source.addParkedEndCityElytraFrame(pos,new CompoundTag(fields));throw new AssertionError("foreign frame parked");}
            catch(IllegalArgumentException expected){/* unchanged */}
            check(c.entities.size()==before,"refusal changed generated rows");
        }
        // A regular detached frame row is not implicitly made a parked ship
        // marker by its entity type. Only the existing explicit marker producer
        // may enter the new scoped lane.
        var ordinary=region(facts,at.x(),at.z(),12);
        ordinary.addEntity(pos,raw);
        check(new IntArrayTag(new int[4]).equals(FeatureRegion.entityTags(at,ordinary.chunk(at.x()<<4,at.z()<<4))
                .getFirst().children().get("UUID")),"ordinary frame parking widened");
    }
    /** Detached physical fixture for the pending chest owner: the actual ship
     * placement produces the seed, block state and pending entity, never a
     * synthetic externally supplied loot table. Returns its signed position. */
    public static BlockPos savedPendingChest(Path assets,Path folder)throws Exception{
        var facts=FeatureFacts.open(assets.resolve("features.gz"));
        var templates=StockStructureTemplates.open(assets.resolve("server-26.4.1.jar"));
        int x=10,y=60,z=8;long seed=1;
        var piece=piece(templates.template("minecraft:end_city/ship"),x,y,z,0);var bb=piece.box();
        for(int cz=bb.minZ()>>4;cz<=(bb.maxZ()>>4);cz++)for(int cx=bb.minX()>>4;cx<=(bb.maxX()>>4);cx++){
            var center=new ChunkPos(cx,cz);var r=region(facts,cx,cz,seed);
            new StructureTemplatePlacement(templates,facts,r,cx,cz).place(piece,WorldgenRandom.xoroshiro(27),new FeatureRegion.Pos(x,y,z));
            for(var row:FeatureRegion.blockEntityTags(r.chunk(cx<<4,cz<<4))){
                var fields=row.children();
                if(new StringTag("minecraft:chests/end_city_treasure").equals(fields.get("LootTable"))){
                    cold(r,center,seed,folder);
                    return new BlockPos(((IntTag)fields.get("x")).value(),((IntTag)fields.get("y")).value(),((IntTag)fields.get("z")).value());
                }
            }
        }
        throw new AssertionError("actual ship did not produce a pending chest");
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and template bundle");
        var facts=FeatureFacts.open(Path.of(ff));var templates=StockStructureTemplates.open(Path.of(bundle));
        var ship=templates.template("minecraft:end_city/ship");
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        var folder=Files.createTempDirectory("stock-endcity-ship");
        int columns=0,sentries=0,frames=0,blockEntities=0,sidecars=0;boolean fenced=false;
        try{
            for(long[] setup:new long[][]{{0,0,1},{-17,3,47}})for(int turn=0;turn<4;turn++){
                int sx=(int)setup[0],sz=(int)setup[1];long seed=setup[2];
                int x=(sx<<4)+10,y=60,z=(sz<<4)+8;
                var piece=piece(ship,x,y,z,turn);var bb=piece.box();
                int shipSentries=0,shipFrames=0;
                for(int cz=bb.minZ()>>4;cz<=(bb.maxZ()>>4);cz++)for(int cx=bb.minX()>>4;cx<=(bb.maxX()>>4);cx++){
                    var center=new ChunkPos(cx,cz);var r=region(facts,cx,cz,seed);var placer=WorldgenRandom.xoroshiro(27);
                    var owner=new StructureTemplatePlacement(templates,facts,r,cx,cz);
                    owner.place(piece,placer,new FeatureRegion.Pos(x,y,z));
                    var c=r.chunk(cx<<4,cz<<4);String label=seed+"/"+turn+"/"+center;
                    for(int i=0;i<c.blocks.length;i++)compare(ref,transcript,c.blocks[i],label+" state at "+i);
                    for(var ticks:List.of(c.blocksScheduled,c.fluidsScheduled)){
                        compare(ref,transcript,ticks.size(),label+" ticks");
                        for(var t:ticks.values())for(int value:new int[]{t.kind(),t.pos().x(),t.pos().y(),t.pos().z(),t.priority()})compare(ref,transcript,value,label+" tick");
                    }
                    for(var marked:c.post){
                        compare(ref,transcript,marked.size(),label+" post");
                        for(int m:marked)compare(ref,transcript,m,label+" post");
                    }
                    var tags=FeatureRegion.blockEntityTags(c);
                    compareList(ref,transcript,new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags)),label+" block entities");
                    blockEntities+=tags.size();
                    compare(ref,transcript,placer.nextInt(),label+" piece RNG");
                    compare(ref,transcript,r.regionRandom().nextInt(),label+" region RNG");
                    compareList(ref,transcript,new ListTag(c.entities.isEmpty()?0:10,new ArrayList<Tag>(c.entities)),label+" raw entities");
                    var residents=FeatureRegion.entityTags(center,c);
                    compareList(ref,transcript,new ListTag(residents.isEmpty()?0:10,new ArrayList<Tag>(residents)),label+" parked entities");
                    byte[] body=cold(r,center,seed,folder);word(disk,body.length);disk.write(body);
                    if(!residents.isEmpty())sidecars++;
                    for(int i=0;i<residents.size();i++){
                        var resident=residents.get(i);
                        switch(((StringTag)resident.children().get("id")).value()){
                            case "minecraft:item_frame" -> {
                                shipFrames++;
                                var raw=(CompoundTag)c.entities.get(i);
                                check(new IntArrayTag(new int[4]).equals(raw.children().get("UUID")),"native raw zero marker preserved");
                                check(ParkedEntityUuids.at(center,i).equals(resident.children().get("UUID")),"native parked elytra UUID");
                                if(!fenced){fences(facts,r,center,raw);fenced=true;}
                            }
                            case "minecraft:shulker" -> shipSentries++;
                            default -> throw new AssertionError("unexpected ship entity");
                        }
                    }
                    columns++;
                }
                check(shipFrames==1&&shipSentries==3,"actual ship markers");
                sentries+=shipSentries;frames+=shipFrames;
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        check(columns==48&&sentries==24&&frames==8&&blockEntities==32&&fenced,"native ship marker coverage");
        check(transcript.size()==4757816&&digest(transcript.toByteArray()).equals(
                "dcaed96e4e41aa559253d54649424412e6647c70deba0b8b6f1a855d57cbb8f7"),"native ship transcript");
        System.out.printf("%d columns, %d sentries, %d parked frames, %d block entities, %d sidecars, %d bytes sha256 %s; %d cold terrain bytes sha256 %s%n",
                columns,sentries,frames,blockEntities,sidecars,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
