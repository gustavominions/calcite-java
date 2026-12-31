package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockLevelRandom;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Production per-dimension level-turn cut and physical periodic/stop
 * save path, with no players and an empty native map only. */
public final class OnlineEmptyRaidsDataTest {
    private static final List<String> DIMENSIONS=List.of("overworld","the_end","the_nether");
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static CompoundTag read(Path world,String dimension)throws Exception{
        var file=world.resolve("dimensions/minecraft/"+dimension+"/data/minecraft/raids.dat");
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
        check(named.name().isEmpty(),"native saved-data root name");
        var body=(CompoundTag)named.tag();
        check(body.children().keySet().equals(Set.of("data","DataVersion"))
                &&new IntTag(MinecraftProtocol.DATA_VERSION).equals(body.children().get("DataVersion")),"native saved-data envelope");
        return (CompoundTag)body.children().get("data");
    }
    private static void ticks(Path world,int count)throws Exception{
        for(var dimension:DIMENSIONS)
            check(read(world,dimension).equals(new CompoundTag(Map.of("next_id",new IntTag(1),"tick",new IntTag(count)))),
                    "actual "+dimension+" empty raid count differs: "+read(world,dimension));
    }
    private static void step(PreparedCohortService.TicketedWorld owner,int count)throws Exception{
        for(int i=0;i<count;i++){
            owner.handedMillis(1000+owner.gameTime()*50);
            owner.settleBeforeGlobalPhase();owner.tick();
        }
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given),temp=Files.createTempDirectory("ordinary-online-empty-raids");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("logs"));
            StockWorldInitializer.createFlat(world,assets,42);
            if(!Files.getFileStore(world).supportsFileAttributeView("unix")
                    ||Files.readAttributes(world,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey()==null){
                System.out.println("ordinary empty raids exact physical identity unavailable");return;
            }
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var normal=new AtomicBoolean(true);
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
                save.enableTicketedBootstrap();
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},normal::get,true,false,
                        id->StockLevelRandom.dimensionSeed(47,id));
                factory.ordinaryRaidCheckpoints(true);
                try(var owner=factory.open(save,lane)){
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("raids",0);
                    step(owner,12);owner.checkpointLocalWorld();ticks(world,12);
                    normal.set(false);step(owner,21);normal.set(true);
                    step(owner,187);owner.checkpointLocalWorld();ticks(world,12);
                    step(owner,8);
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"ordinary real periodic cut absent");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                    ticks(world,207);
                    step(owner,196);ticks(world,207);
                }
                ticks(world,403);
                check(save.checkpointDrainedRescue(),"ordinary actual dimension data did not retire");
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){ticks(world,403);}
            System.out.println("actual peer-free stock level turns: 3 dimensions, raids gamerule off, paused 21, clean before 200, periodic 207 / stop 403, physical typed journal cold exact");
        }finally{try(var walk=Files.walk(temp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
