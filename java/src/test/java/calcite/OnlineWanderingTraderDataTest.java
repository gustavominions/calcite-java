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

/** Actual peer-free ordinary online Overworld turn and periodic/stop
 * saved-data owner, no trader entity admitted or player/test override. */
public final class OnlineWanderingTraderDataTest {
    private static final String KEY="data/minecraft/wandering_trader.dat";
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static CompoundTag read(Path world)throws Exception{
        var raw=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(world.resolve(KEY))),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)raw.tag()).children().get("data");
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
        Path assets=Path.of(given),temp=Files.createTempDirectory("ordinary-online-empty-trader");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("logs"));
            StockWorldInitializer.createFlat(world,assets,42);
            Path file=world.resolve(KEY);
            if(!Files.getFileStore(file.getParent()).supportsFileAttributeView("unix")
                    ||Files.readAttributes(file.getParent(),java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey()==null){
                System.out.println("ordinary trader exact physical identity unavailable on this filesystem");
                return;
            }
            var fields=new HashMap<String,Tag>();fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
            fields.put("data",new CompoundTag(Map.of("spawn_delay",new IntTag(1200))));
            byte[] before=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
            Files.write(file,before);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var normal=new AtomicBoolean(true);var seedCalls=new AtomicInteger();
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
                save.enableTicketedBootstrap();
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},normal::get,true,false,
                        id->{if(id.equals("minecraft:wandering_trader")){seedCalls.incrementAndGet();return 22;}return StockLevelRandom.dimensionSeed(47,id);});
                factory.ordinaryTraderCheckpoints(true);
                // The actual ordinary data owner is separate from all
                // asynchronous/peer/managed admission and sync=false groups.
                var owner=factory.open(save,lane);
                try(owner){
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
                    owner.stockGameRules().set("spawn_monsters",0);
                    owner.stockGameRules().set("spawn_mobs",0);step(owner,12);
                    owner.stockGameRules().set("spawn_mobs",1);owner.stockGameRules().set("spawn_wandering_traders",0);step(owner,12);
                    owner.stockGameRules().set("spawn_wandering_traders",1);normal.set(false);step(owner,12);normal.set(true);
                    step(owner,1199);owner.checkpointLocalWorld();
                    check(Arrays.equals(before,Files.readAllBytes(file)),"non-normal/disabled/partial minute changed actual trader data");
                    step(owner,1);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual periodic cut absent");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                    check(read(world).children().isEmpty(),"native 22 no-player draw did not reset delay/chance");
                    step(owner,1200);
                    check(read(world).children().isEmpty(),"uncheckpointed native minute prematurely published");
                }
                check(read(world).equals(new CompoundTag(Map.of("spawn_delay",new IntTag(22800)))),"actual ordinary stop did not save trader delay");
                check(seedCalls.get()==1,"trader did not own its one independent seed");
                check(save.checkpointDrainedRescue(),"ordinary stop's exact typed trader bank did not retire");
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                check(read(world).equals(new CompoundTag(Map.of("spawn_delay",new IntTag(22800)))),"actual cold trader file differs");
            }
            System.out.println("actual peer-free ordinary online Overworld: gated countdown, independent seed 22, periodic full reset, another dirty minute saved on stop, typed journal retired and cold exact");
        }finally{try(var walk=Files.walk(temp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
