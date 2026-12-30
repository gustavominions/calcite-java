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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** Native detached stock JukeboxBlock shape, not playback or live admission. */
public final class StockJukeboxShapeTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),JUKEBOX=SurfaceAssets.state("minecraft:jukebox");
    private static final ChunkPos CENTER=new ChunkPos(-19,-11);
    private static final long SEED=83;
    private static final List<String> NAMES=List.of("chest","trapped_chest","copper_chest","exposed_copper_chest",
            "weathered_copper_chest","oxidized_copper_chest","waxed_copper_chest","waxed_exposed_copper_chest",
            "waxed_weathered_copper_chest","waxed_oxidized_copper_chest");
    private static final List<String> CONTROLS=List.of("air","stone","barrel","shulker_box","hopper","dispenser","dropper",
            "crafter","furnace","blast_furnace","smoker","brewing_stand","chiseled_bookshelf","decorated_pot",
            "jukebox","ender_chest","oak_shelf");
    private static final List<String> HALVES=List.of("single","left","right");
    private static final List<String> FACES=List.of("north","east","south","west");
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static String hash(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static int juke(boolean record,boolean mode){
        return FeatureFacts.property(FeatureFacts.property(JUKEBOX,"has_record",Boolean.toString(record)),
                "playlist_mode",Boolean.toString(mode));
    }
    private static int chest(String block,String half,String facing,boolean wet){
        int state=SurfaceAssets.state("minecraft:"+block);
        state=FeatureFacts.property(state,"type",half);
        state=FeatureFacts.property(state,"facing",facing);
        return FeatureFacts.property(state,"waterlogged",Boolean.toString(wet));
    }
    private static FeatureRegion blank(FeatureFacts facts){
        int[] states=new int[16384],heights=new int[256];Arrays.fill(states,STONE);Arrays.fill(heights,64);
        var fill=new NoiseTerrain.Chunk(LEVEL,states,heights,heights,Collections.nCopies(4,List.<Integer>of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(fill)).toList();
        return FeatureRegion.withRetainedBiomes(CENTER.x(),CENTER.z(),facts,chunks,SEED,(x,y,z)->"minecraft:plains",null,63,64,false);
    }
    private static void scalar(FeatureRegion region,FeaturePredicates predicates,ByteArrayOutputStream out,
                               ByteBuffer ref,int above){
        var at=new FeatureRegion.Pos((CENTER.x()<<4)+8,8,(CENTER.z()<<4)+8);
        region.set(at.move(0,1,0),above,18);
        word(out,above);if(ref!=null)check(ref.getInt()==above,"native above state");
        for(boolean record:new boolean[]{false,true})for(boolean current:new boolean[]{false,true}){
            int state=juke(record,current);region.set(at,state,18);
            for(int direction=0;direction<6;direction++){
                int neighbor=direction==1?above:STONE;
                int result=CommonNeighborTopology.update("JukeboxBlock",predicates,region,at,state,direction,neighbor);
                word(out,result);
                if(ref!=null)check(ref.getInt()==result,"native stock shape "+above+"/"+record+"/"+current+"/"+direction);
                boolean expected=NAMES.contains(FeatureFacts.block(above).substring(10))
                        &&FeatureFacts.property(above,"type","single")==above;
                check(result==juke(record,expected),"static shape must preserve record and set exact stock mode");
            }
        }
    }
    private static FeatureRegion.Pos physical(FeatureRegion region,StockTemplateJoins joins,int index,int above,int pair,int side){
        int x=(CENTER.x()<<4)+2+(index%4)*4,z=(CENTER.z()<<4)+2+((index/4)%4)*4,y=4+(index/16)*5;
        var at=new FeatureRegion.Pos(x,y,z);
        region.set(at,juke(false,index%2==0),18);
        region.set(at.move(0,1,0),above,18);
        if(pair>=0)region.set(NetherDecoration.moved(at.move(0,1,0),NetherDecoration.SIDES[side]),pair,18);
        joins.face(at,1);
        return at;
    }
    private static int clockwise(int d){return switch(d){case 2->5;case 5->3;case 3->4;case 4->2;default->throw new AssertionError(d);};}
    private static byte[] cold(FeatureRegion r)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,ChunkProperties.vanilla26_4_1().biomeCount(),
                VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:plains")));
        var empty=new CompoundTag(Map.of());
        var structures=new LinkedHashMap<String,Tag>();structures.put("References",empty);structures.put("starts",empty);
        for(var at:FeatureDependencyPlan.window(CENTER,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(4,biome));
            var c=r.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,SEED,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),new CompoundTag(structures),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(CENTER,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        var tmp=Files.createTempDirectory("stock-jukebox-shape");
        try{
            byte[] bytes=saved.bytes();
            try(var mca=AnvilRegionFile.open(tmp,CENTER.regionX(),CENTER.regionZ(),false)){saved.writeTo(mca,AnvilCompression.DEFLATE,123);}
            try(var mca=AnvilRegionFile.open(tmp,CENTER.regionX(),CENTER.regionZ(),false)){
                byte[] from=mca.read(CENTER).orElseThrow();check(Arrays.equals(bytes,from),"cold held FULL bytes");
                var doc=ChunkNbtDocument.read(from);
                var rows=all.get(CENTER).blockEntities();
                check(doc.tag().children().get("block_entities").equals(new ListTag(10,new ArrayList<Tag>(rows))),"cold pending block entities");
                check(SavedChunkTicks.WORLDGEN.read(CENTER,doc.tag()).equals(all.get(CENTER).ticks()),"cold queue rows");
                var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,4,true));
                var actual=r.chunk(CENTER.x()<<4,CENTER.z()<<4);
                for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold playlist state");
            }
            return bytes;
        }finally{
            try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(ff==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(ff));
        check(Set.copyOf(facts.resolve("block","#minecraft:jukebox_containers")).equals(
                Set.copyOf(NAMES.stream().map(s->"minecraft:"+s).toList())),"whole stock tag");
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var raw=new ByteArrayOutputStream();var r=blank(facts);
        var predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(0,64,63));int tests=0;
        for(String name:NAMES)for(String half:HALVES)for(String face:FACES)for(boolean water:new boolean[]{false,true}){
            scalar(r,predicates,raw,ref,chest(name,half,face,water));tests+=24;
        }
        for(String name:CONTROLS){scalar(r,predicates,raw,ref,SurfaceAssets.state("minecraft:"+name));tests+=24;}
        int rng=r.regionRandom().nextInt();word(raw,rng);if(ref!=null)check(ref.getInt()==rng,"native scalar RNG");
        r=blank(facts);var joins=new StockTemplateJoins(r,2);int index=0;
        for(String name:NAMES)for(String half:HALVES)for(String face:FACES){
            int side=clockwise(FeaturePredicates.direction(face));if(!half.equals("left"))side^=1;
            int pair=half.equals("single")?-1:chest(name,half.equals("left")?"right":"left",face,false);
            var at=physical(r,joins,index++,chest(name,half,face,false),pair,side);
            check(r.state(at)==juke(false,half.equals("single")),"actual dry stock pair mode "+name+"/"+half);
        }
        for(String name:CONTROLS.subList(0,7)){
            var at=physical(r,joins,index++,SurfaceAssets.state("minecraft:"+name),-1,0);
            check(r.state(at)==juke(false,false),"ordinary excluded container "+name);
        }
        var at=physical(r,joins,index++,SurfaceAssets.state("minecraft:ender_chest"),-1,0);
        check(r.state(at)==juke(false,false),"excluded ender chest");
        rng=r.regionRandom().nextInt();word(raw,index);word(raw,rng);
        if(ref!=null)check(ref.getInt()==index&&ref.getInt()==rng,"physical native edge/RNG");
        var chunk=r.chunk(CENTER.x()<<4,CENTER.z()<<4);
        for(int state:chunk.blocks){word(raw,state);if(ref!=null)check(ref.getInt()==state,"native physical edge state");}
        var rows=FeatureRegion.blockEntityTags(chunk);
        check(rows.stream().allMatch(row->row.children().get("id").equals(new StringTag("DUMMY"))
                &&row.children().get("keepPacked").equals(new ByteTag((byte)1))),"only ordinary waiting stock markers");
        var bytes=NbtCodec.writeNetwork(new ListTag(10,new ArrayList<Tag>(rows)));
        if(ref!=null){
            byte[] nativeRows=new byte[ref.getInt()];ref.get(nativeRows);
            check(NbtCodec.readNetwork(nativeRows).equals(NbtCodec.readNetwork(bytes)),"native typed waiting block entity rows");
            check(!ref.hasRemaining(),"native trailing bytes");
        }
        word(raw,bytes.length);raw.write(bytes);
        check(tests==6168&&index==128&&rows.size()==334&&raw.size()==108292&&hash(raw.toByteArray()).equals(
                "8cf613c0ad6bc4942f3e77b98083ded2f48fb4088f4db21d14a541ea8ac69034"),"pinned shape and typed waiting row transcript");
        byte[] cold=cold(r);
        check(cold.length==44966&&hash(cold).equals(
                "d2c822fd9c6b16bfd1a93f28ba06c5b820c4b6dddb75ebd1ef873c932565fb0b"),"pinned physical FULL bytes");
        System.out.printf("%d stock shape checks, %d dry physical edges, %d waiting rows; %d Java transcript bytes %s; %d cold FULL bytes %s%n",
                tests,index,rows.size(),raw.size(),hash(raw.toByteArray()),cold.length,hash(cold));
    }
}
