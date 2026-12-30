package calcite.runtime;

import calcite.config.OrderedProperties;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary Mob.inside_walk no-fire rain suffix, including physical
 * stationary and moving retained dead/living stock bodies. */
public final class StockResidentRainReadOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID ID=new UUID(1785,620);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(boolean noAi,boolean dead,boolean seam){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:cow"));
        f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(seam?15.7:8.5,75,seam?15.7:8.5)));
        f.put("Motion",vec(new Vec3(0,0,0)));f.put("fall_distance",new DoubleTag(0));
        f.put("Health",new FloatTag(dead?0:10));f.put("DeathTime",new ShortTag((short)0));
        f.put("NoAI",new ByteTag((byte)(noAi?1:0)));f.put("NoGravity",new ByteTag((byte)1));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Fire",new ShortTag((short)0));
        f.put("OnGround",new ByteTag((byte)0));return new CompoundTag(f);
    }
    private static String slots(TicketedStockLevel level){
        return String.join(" ",level.residentReadStatusSlots().stream().map(r->r.key()+":"+r.status()).toList());
    }
    private static byte[] raw(Path folder,ChunkPos at)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static CompoundTag scene(Path path,TicketedStockLevel level,List<ChunkPos> all,StockSpawnSettings climate,
                                     boolean noAi,boolean dead,boolean seam,int mode,List<String> nativeRows)throws Exception{
        var disk=new ItemEntityAnvil(path);var source=row(noAi,dead,seam);
        disk.initializeIfAbsent(C,List.of(source),0,()->{});
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var bodyOwner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        bodyOwner.bindBodySeeds(new RegionCounters.Seeds(155L,0),()->0L);
        var weather=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                new PreparedOverworldEnvironment.Weather(0,30,30,mode!=0,false,false),Map.of(),Set.of(DIM),false),
                Map.of(DIM,new Random(1)));
        java.util.function.BooleanSupplier raining=()->weather.levels(DIM).orElseThrow().raining();
        bodyOwner.residentRain(at->raining.getAsBoolean()&&level.light(at,true)==15&&level.skyExposed(at)
                &&level.biome(at).map(b->climate.rains(b,at.x(),at.y(),at.z(),63)).orElse(false));
        bodyOwner.nativeSlimeRainFacts(raining,climate,63);
        for(var at:all)bodyOwner.activate(at);
        var before=bodyOwner.loadedColumns();level.clearResidentReadSlots();
        var at=new BlockPos(seam?15:8,75,seam?15:8);
        boolean visible=level.light(at,true)==15&&level.skyExposed(at);
        eq(visible,mode!=3,"actual roof/light");eq(raining.getAsBoolean(),mode!=0,"actual weather");
        if(visible)eq(climate.rains(level.biome(at).orElseThrow(),at.x(),at.y(),at.z(),63),mode!=2,"physical biome");
        bodyOwner.tick(List.of(C),1,2);
        var body=bodyOwner.mobViews().getFirst();eq(body.uuid(),ID,"identity");
        String why=mode+"/"+seam+"/"+noAi+"/"+dead;
        eq(slots(level),nativeRows.get((seam?4:0)+mode),why+" native slots");
        eq(body.position(),new Vec3(seam?15.7:8.5,75,seam?15.7:8.5),why+" position");
        // The rain suffix never draws RNG, changes no body state and opens no owner.
        eq(bodyOwner.loadedColumns(),before,why+" holder order");
        bodyOwner.flush(1,()->{});
        var cold=new ItemEntityAnvil(path).read(C).entities();
        eq(cold.size(),1,why+" physical entity");eq(cold.getFirst().children().get("Pos"),vec(body.position()),why+" physical position");
        return cold.getFirst();
    }
    private static int run(Path tmp,String biome,boolean roof,int mode,Path assets,StockSpawnSettings climate,List<String> nativeRows)throws Exception{
        Path root=tmp.resolve("world-"+mode);
        var p=new OrderedProperties();p.set("level-seed","155");p.set("level-type","minecraft:flat");p.set("generate-structures","false");
        p.set("generator-settings","{\"biome\":\""+biome+"\",\"layers\":[{\"height\":128,\"block\":\"minecraft:stone\"}"
                +(roof?",{\"height\":16,\"block\":\"minecraft:air\"},{\"height\":1,\"block\":\"minecraft:stone\"}":"")+"],\"structure_overrides\":[]}");
        StockWorldInitializer.createFromProperties(root,assets,p,false,VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")));
        var all=new ArrayList<ChunkPos>();for(int z=-1;z<=2;z++)for(int x=-1;x<=2;x++)all.add(new ChunkPos(x,z));
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var physical=new LinkedHashMap<ChunkPos,byte[]>();
        try(var world=SavedWorldStart.openForStockStartup(root,null,null,0)){
            var surfaces=SurfaceAssets.open(assets.resolve("surface.json.gz"));
            var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));
            var facts=assets.resolve("features.gz");
            world.initializeStockSpawn(surfaces,carvers,facts,null,TICKS);
            var g=world.stockGeneration(DIM,surfaces,carvers,facts,null);
            for(var at:all){
                var c=g.begin(at);while(c.advance()){}
                var doc=FreshStockLighting.finish(at,c.take().orElseThrow(),true,TICKS,0).document();
                try(var out=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(out,AnvilCompression.DEFLATE,1);}
                physical.put(at,raw(folder,at));
            }
        }
        int scenes=0;
        try(var world=SavedWorldStart.open(root)){
            var g=world.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
            var disk=world.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(4,1,disk,g,new Immediate(),true,TICKS,()->0L,BOUNDS);var hold=level.holdSpawn(C)){
                level.restoreTickets(all.stream().map(at->new TicketSavedData.Restored(at,
                        new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var at:all)StockLocalBlockCommandOwnerTest.load(level,at);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                for(boolean seam:new boolean[]{false,true})for(boolean noAi:new boolean[]{true,false})for(boolean dead:new boolean[]{false,true}){
                    var result=scene(tmp.resolve("entities-"+mode+"-"+scenes),level,all,climate,noAi,dead,seam,mode,nativeRows);
                    if(mode==0)clearBodies.put(seam+"/"+noAi+"/"+dead,result);
                    else eq(result,clearBodies.get(seam+"/"+noAi+"/"+dead),"unchanged complete physical body");
                    scenes++;
                }
                for(var row:physical.entrySet())eq(Arrays.equals(raw(folder,row.getKey()),row.getValue()),true,"physical read-only terrain");
            }
        }
        return scenes;
    }
    private static final Map<String,CompoundTag> clearBodies=new HashMap<>();
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var climate=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
        List<String> rows;
        try(var in=Objects.requireNonNull(StockResidentRainReadOwnerTest.class.getResourceAsStream("stock-resident-rain-read-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines()
                    .map(s->s.split(" ",5)[4]).toList();
        }
        var tmp=Files.createTempDirectory("stock-resident-rain-read");
        try{
            int scenes=run(tmp,"minecraft:plains",false,0,assets,climate,rows)
                    +run(tmp,"minecraft:plains",false,1,assets,climate,rows)
                    +run(tmp,"minecraft:snowy_plains",false,2,assets,climate,rows)
                    +run(tmp,"minecraft:plains",true,3,assets,climate,rows);
            System.out.println(scenes+" physical ordinary resident rain/no-rain turns; native FULL/BIOMES slot order, exact cold entity bodies, unchanged held Anvil terrain");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
