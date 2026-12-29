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

/** The real stock ShipwreckPiece caller: settlement, overlap, markers, native saved owner order. */
public final class StockShipwreckOwnerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final String[] NAMES={"with_mast","rightsideup_full","sideways_full_degraded","upsidedown_full"};
    private static final int[][] POS={{0,0},{-17,3},{19,-33},{5,-9}};
    private static final long[] SEEDS={1,47,93017,1293};
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static FeatureRegion makeRegion(FeatureFacts facts,int cx,int cz,long seed,boolean beach){
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water");
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int h=40+((((cx+dx)*16+x)*7+((cz+dz)*16+z)*3)&7);
                int i=z*16+x;floor[i]=h;surface[i]=beach?h:60;
                for(int y=0;y<LEVEL.height();y++)states[y*256+i]=y<h?stone:!beach&&y<60?water:FeatureRegion.AIR;
            }
            chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,
                    Collections.nCopies(6,List.<Integer>of()))));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->"minecraft:plains",null,63,96,false);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer nativeBody,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(nativeBody!=null){int expected=nativeBody.getInt();if(expected!=n)throw new AssertionError(label+" expected "+expected+" got "+n);}
    }
    // NBT compounds are unordered. Keep exact list order and every value,
    // with a deterministic key order for the committed native transcript.
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag compound){
            var sorted=new TreeMap<String,Tag>();
            compound.children().forEach((key,value)->sorted.put(key,canonical(value)));
            return new CompoundTag(sorted);
        }
        if(tag instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(StockShipwreckOwnerTest::canonical).toList());
        return tag;
    }
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static StructureStarts.Piece piece(StockStructureTemplates.Template t,String name,int x,int y,int z,int turn,boolean beach){
        int loX=Integer.MAX_VALUE,hiX=Integer.MIN_VALUE,loZ=Integer.MAX_VALUE,hiZ=Integer.MIN_VALUE;
        for(int tx:new int[]{0,t.sizeX()-1})for(int tz:new int[]{0,t.sizeZ()-1}){
            int[] p=StructureStarts.transform(tx,tz,turn,4,15);
            loX=Math.min(loX,x+p[0]);hiX=Math.max(hiX,x+p[0]);loZ=Math.min(loZ,z+p[1]);hiZ=Math.max(hiZ,z+p[1]);
        }
        return new StructureStarts.Piece("minecraft:shipwreck",new StructureStarts.Box(loX,y,loZ,hiX,y+t.sizeY()-1,hiZ),
                -1,0,Map.of("TPX",new IntTag(x),"TPY",new IntTag(y),"TPZ",new IntTag(z),
                "Rot",new StringTag(TURNS[turn]),"Template",new StringTag(name),
                "isBeached",new ByteTag((byte)(beach?1:0)),"height_adjusted",new ByteTag((byte)0)));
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
            byte[] body=mca.read(pos).orElseThrow();check(Arrays.equals(bytes,body),"cold shipwreck terrain bytes");
            var doc=ChunkNbtDocument.read(body);
            check(doc.tag().children().get("block_entities").equals(expected),"cold native shipwreck block entities");
            var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,6,true));
            var actual=r.chunk(pos.x()<<4,pos.z()<<4);
            for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold actual shipwreck block");
        }
        return bytes;
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and verified jigsaw bundle");
        var facts=FeatureFacts.open(Path.of(ff));var templates=StockStructureTemplates.open(Path.of(bundle));
        ByteBuffer expected=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        var folder=Files.createTempDirectory("stock-shipwreck-owner");
        int cases=0,rows=0,placedChests=0;
        try{
            for(int j=0;j<NAMES.length;j++)for(int rotation=0;rotation<4;rotation++){
                int cx=POS[j][0],cz=POS[j][1];long seed=SEEDS[j];boolean beach=j==0;
                var r=makeRegion(facts,cx,cz,seed,beach);var center=new ChunkPos(cx,cz);
                String name="minecraft:shipwreck/"+NAMES[j];
                var t=templates.template(name);
                int x=(cx<<4)+(rotation==2?4:0),z=(cz<<4)+(rotation==1?-8:-5),y=90;
                var piece=piece(t,name,x,y,z,rotation,beach);
                var placer=WorldgenRandom.xoroshiro(27);
                var owner=new ShipwreckPlacement(templates,facts,r,cx,cz);
                int chest=SurfaceAssets.state("minecraft:chest");
                for(int i=0;i<20;i++){
                    var at=new FeatureRegion.Pos((cx<<4)+(i*3&15),12+i/16,(cz<<4)+(i*7&15));
                    check(r.set(at,chest,2)&&r.blockEntity(at,"minecraft:chest"),"initial stock chest");
                    r.lootChest(at,"minecraft:chests/simple_dungeon",i+1L);
                }
                ListTag list=null;
                for(int pass=0;pass<2;pass++){
                    String label=NAMES[j]+"/"+rotation+"/"+pass;
                    piece=owner.place(piece,placer);
                    var b=piece.box();
                    for(int value:new int[]{b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ()})compare(expected,transcript,value,label+" settled bounds");
                    var c=r.chunk(cx<<4,cz<<4);
                    for(int i=0;i<c.blocks.length;i++)compare(expected,transcript,c.blocks[i],label+" state at "+i);
                    for(var ticks:List.of(c.blocksScheduled,c.fluidsScheduled)){
                        compare(expected,transcript,ticks.size(),label+" ticks");
                        for(var tick:ticks.values()){
                            for(int value:new int[]{tick.kind(),tick.pos().x(),tick.pos().y(),tick.pos().z(),tick.priority()})compare(expected,transcript,value,label+" tick");
                        }
                    }
                    for(var marked:c.post){
                        compare(expected,transcript,marked.size(),label+" marks");
                        for(int m:marked)compare(expected,transcript,m,label+" mark");
                    }
                    var tags=FeatureRegion.blockEntityTags(c);
                    list=new ListTag(tags.isEmpty()?0:10,new ArrayList<Tag>(tags));
                    byte[] payload=NbtCodec.writeNetwork(canonical(list));
                    if(expected!=null){
                        byte[] nativeBytes=new byte[expected.getInt()];expected.get(nativeBytes);
                        var nativeList=(ListTag)NbtCodec.readNetwork(nativeBytes);
                        if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeList)))){
                            for(int at=0;at<Math.min(nativeList.elements().size(),list.elements().size());at++)if(!nativeList.elements().get(at).equals(list.elements().get(at))){
                                System.err.println("row "+at+" expected "+nativeList.elements().get(at)+"\nactual "+list.elements().get(at));break;
                            }
                            throw new AssertionError(label+" native block entity values/order; "+nativeList.elements().size()+"/"+list.elements().size());
                        }
                    }
                    word(transcript,payload.length);transcript.write(payload);
                    rows+=tags.size();
                    for(var tag:tags)if(tag.children().get("LootTable") instanceof StringTag table
                            &&table.value().startsWith("minecraft:chests/shipwreck_"))placedChests++;
                    cases++;
                    if(pass==0)for(var row:tags.stream().sorted(Comparator.comparingInt((CompoundTag tag)->((IntTag)tag.children().get("x")).value()).thenComparingInt(tag->((IntTag)tag.children().get("y")).value()).thenComparingInt(tag->((IntTag)tag.children().get("z")).value())).toList()){
                        var fields=row.children();
                        int px=((IntTag)fields.get("x")).value(),py=((IntTag)fields.get("y")).value()-31,pz=((IntTag)fields.get("z")).value()+1;
                        if(py<0||(pz>>4)!=cz)continue;
                        var at=new FeatureRegion.Pos(px,py,pz);
                        check(r.set(at,chest,2)&&r.blockEntity(at,"minecraft:chest"),"collision chest");
                        r.lootChest(at,"minecraft:chests/simple_dungeon",980);
                    }
                }
                compare(expected,transcript,placer.nextInt(),NAMES[j]+"/"+rotation+" caller RNG");
                compare(expected,transcript,r.regionRandom().nextInt(),NAMES[j]+"/"+rotation+" region RNG");
                byte[] body=cold(r,center,seed,folder,list);word(disk,body.length);disk.write(body);
            }
            if(expected!=null)check(!expected.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        check(cases==32&&rows==736&&placedChests==64,"shipwreck native proof coverage");
        check(transcript.size()==3522176&&digest(transcript.toByteArray()).equals(
                "efccf3faa3e0a2156de77d673f46541ff3bb2f84ae099c10169b544984ac0d53"),"native shipwreck transcript changed");
        System.out.printf("%d placements, %d saved rows, %d stock chest rows, %d bytes sha256 %s; cold %d bytes sha256 %s%n",
                cases,rows,placedChests,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
