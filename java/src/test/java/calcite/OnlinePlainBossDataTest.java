package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockLevelRandom;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;

/** Actual no-peer ordinary world load, positive periodic saved-data cut
 * and cold stop no-op. No custom boss event packet or command is bound. */
public final class OnlinePlainBossDataTest {
    private static final String KEY="data/minecraft/custom_boss_events.dat";
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static CompoundTag read(Path file)throws Exception{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
        var root=(CompoundTag)named.tag();
        check(named.name().isEmpty()&&root.children().keySet().equals(Set.of("data","DataVersion"))
                &&new IntTag(MinecraftProtocol.DATA_VERSION).equals(root.children().get("DataVersion")),"native world saved-data envelope");
        return (CompoundTag)root.children().get("data");
    }
    private static OnlineWorldFactory factory(Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},()->true,true,false,
                id->StockLevelRandom.dimensionSeed(47,id));
        factory.ordinaryPlainBossCheckpoints(true);return factory;
    }
    private static void bind(PreparedCohortService.TicketedWorld owner)throws Exception{
        owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given),temp=Files.createTempDirectory("ordinary-online-plain-boss");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("logs"));
            StockWorldInitializer.createFlat(world,assets,42);
            var file=world.resolve(KEY);
            if(!Files.getFileStore(world).supportsFileAttributeView("unix")
                    ||Files.readAttributes(world,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey()==null){
                System.out.println("ordinary plaintext boss exact physical identity unavailable");return;
            }
            var data=StockPlainBossDataSaveTest.positive();
            var fields=new LinkedHashMap<String,Tag>();fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));fields.put("data",data);
            byte[] original=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));Files.write(file,original);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
                save.enableTicketedBootstrap();
                try(var owner=factory(assets,registry).open(save,lane)){
                    bind(owner);check(Arrays.equals(original,Files.readAllBytes(file)),"plaintext boss data published during construction");
                    owner.handedMillis(1000);owner.settleBeforeGlobalPhase();owner.tick();
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"ordinary periodic cut absent");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                    check(read(file).equals(data),"actual ordinary positive plaintext boss save differs");
                }
                check(save.checkpointDrainedRescue(),"ordinary positive boss data did not retire");
            }
            var before=Files.readAllBytes(file);var identity=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
                save.enableTicketedBootstrap();
                try(var owner=factory(assets,registry).open(save,lane)){bind(owner);}
                var after=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                check(read(file).equals(data)&&Arrays.equals(before,Files.readAllBytes(file))&&identity.fileKey().equals(after.fileKey())
                        &&identity.lastModifiedTime().equals(after.lastModifiedTime()),"cold native positive-load stop did not retain the exact file");
                check(save.checkpointDrainedRescue(),"ordinary no-op boss intent did not retire");
            }
            System.out.println("actual ordinary local plaintext boss load: eight saved rows converted to canonical gzip by periodic save, cold stop exact inode/mtime/bytes, journal retired; no command/viewer path");
        }finally{try(var walk=Files.walk(temp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
