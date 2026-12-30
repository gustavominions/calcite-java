package calcite.runtime;

import calcite.config.OrderedProperties;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary small Fireball.go rain before baseTick/quiet reignition. */
public final class StockSmallFireballRainOwnerTest {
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
    private static CompoundTag row(boolean moving){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:small_fireball"));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(new Vec3(8.5,-50,8.5)));
        f.put("Motion",vec(new Vec3(moving?.05:0,0,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)20));
        f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("acceleration_power",new DoubleTag(.1));return new CompoundTag(f);
    }
    private static String slots(TicketedStockLevel level){
        return String.join("",level.residentReadStatusSlots().stream().map(r->r.key()+":"+r.status()+",").toList());
    }
    private static byte[] raw(Path folder,ChunkPos at)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil disk,List<ChunkPos> all,StockSpawnSettings climate,boolean rain)throws Exception{
        var bodyOwner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        bodyOwner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3053L,0),0));
        bodyOwner.nativeSlimeRainFacts(()->rain,climate,63);
        for(var at:all)bodyOwner.activate(at);
        return bodyOwner;
    }
    private static CompoundTag scene(Path path,TicketedStockLevel level,List<ChunkPos> all,StockSpawnSettings climate,
                                     boolean moving,boolean cold,int mode,List<String> nativeRows)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(moving)),0,()->{});
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        physics.nativeGroundPosts(e->{throw new AssertionError("unowned ground/splash source");});
        physics.nativeProjectileSplashSound(e->{throw new AssertionError("small fireball quiet_fire never hisses");});
        var bodyOwner=owner(physics,disk,all,climate,mode!=0);
        var tracker=new LiveBlazeFireballTracker();
        var before=bodyOwner.loadedColumns();var at=new BlockPos(8,-50,8);
        eq(level.light(at,true)==15&&level.skyExposed(at),mode!=3,"physical roof");
        if(mode!=3)eq(climate.rains(level.biome(at).orElseThrow(),at.x(),at.y(),at.z(),63),mode!=2,"physical biome");
        for(int t=1;t<=4;t++){
            if(cold&&t==3){
                bodyOwner.unload(C);disk=new ItemEntityAnvil(path);
                bodyOwner=owner(physics,disk,all,climate,mode!=0);tracker.reset();
            }
            var rows=bodyOwner.blazeFireballViews();
            boolean was=rows.getFirst().onFire();
            if(t==1||cold&&t==3){
                eq(was,false,"actual new cold tracker flag");
                eq(tracker.refresh(rows,List.of(),new Vec3(8,-50,8),p->true).size(),1,"no unneeded default flag packet");
            }
            level.clearResidentReadSlots();
            bodyOwner.tick(List.of(C),t,2);
            var nativeRow=nativeRows.get(t-1).split(" ");
            String why=mode+"/"+moving+"/"+cold+"/"+t;
            var ball=bodyOwner.blazeFireballViews().getFirst();eq(ball.uuid(),ID,why+" identity");
            eq(bits(ball.position().x()),Long.parseUnsignedLong(nativeRow[4]),why+" x");
            eq(bits(ball.position().y()),Long.parseUnsignedLong(nativeRow[5]),why+" y");
            eq(bits(ball.velocity().x()),Long.parseUnsignedLong(nativeRow[6]),why+" motion");
            eq(ball.onFire(),Integer.parseInt(nativeRow[9])==1,why+" flag sampled before reignition");
            eq(bodyOwner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(nativeRow[10]),why+" native RNG");
            eq(slots(level),nativeRow[12],why+" ordinary rain FULL/BIOMES suffix");
            var packets=tracker.refresh(bodyOwner.blazeFireballViews(),List.of(),new Vec3(8,-50,8),p->true);
            byte[] flag=calcite.wire.PlayEntityMetadata.write(new calcite.wire.PlayEntityMetadata.Update(ball.entity(),List.of(
                new calcite.wire.PlayEntityMetadata.Field(0,new calcite.wire.PlayEntityMetadata.Tiny((byte)(ball.onFire()?1:0))))));
            eq(packets.stream().anyMatch(p->Arrays.equals(p,flag)),was!=ball.onFire(),why+" native flag packet");
            eq(bodyOwner.loadedColumns(),before,why+" no new holder");
            bodyOwner.flush(t,()->{});
            var saved=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
            eq(saved.get("Fire"),new ShortTag(Short.parseShort(nativeRow[8])),why+" actual reignited Fire");
            eq(saved.get("Pos"),vec(ball.position()),why+" physical pos");
            eq(saved.get("Motion"),vec(ball.velocity()),why+" physical motion");
            eq(saved.containsKey("extinguish_cooldown"),false,why+" no persisted transient flag");
        }
        return new ItemEntityAnvil(path).read(C).entities().getFirst();
    }
    private static int run(Path tmp,String biome,boolean roof,int mode,Path assets,StockSpawnSettings climate,List<String> nativeRows)throws Exception{
        Path root=tmp.resolve("world-"+mode);
        var p=new OrderedProperties();p.set("level-seed","155");p.set("level-type","minecraft:flat");p.set("generate-structures","false");
        p.set("generator-settings","{\"biome\":\""+biome+"\",\"layers\":[{\"height\":4,\"block\":\"minecraft:stone\"}"
                +(roof?",{\"height\":19,\"block\":\"minecraft:air\"},{\"height\":1,\"block\":\"minecraft:stone\"}":"")+"],\"structure_overrides\":[]}");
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
                for(boolean moving:new boolean[]{false,true})for(boolean cold:new boolean[]{false,true}){
                    String key=moving+"/"+cold;
                    var wanted=nativeRows.stream().filter(r->r.startsWith(mode+" "+moving+" "+cold+" ")).toList();
                    eq(wanted.size(),4,"four native turns");
                    var result=scene(tmp.resolve("entities-"+mode+"-"+scenes),level,all,climate,moving,cold,mode,wanted);
                    if(mode==0)clearBodies.put(key,result);else eq(result,clearBodies.get(key),"same complete saved body despite visual fire");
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
        try(var in=Objects.requireNonNull(StockSmallFireballRainOwnerTest.class.getResourceAsStream("stock-small-fireball-rain-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines()
                    .toList();
        }
        var tmp=Files.createTempDirectory("stock-small-fireball-rain");
        try{
            int scenes=run(tmp,"minecraft:plains",false,0,assets,climate,rows)
                    +run(tmp,"minecraft:plains",false,1,assets,climate,rows)
                    +run(tmp,"minecraft:snowy_plains",false,2,assets,climate,rows)
                    +run(tmp,"minecraft:plains",true,3,assets,climate,rows);
            System.out.println(scenes+" actual physical small fireball air/rain/biome/roof scenes, 64 native turns, exact movement/RNG/flag/save, quiet extinguish and cold constructor, unchanged terrain");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
