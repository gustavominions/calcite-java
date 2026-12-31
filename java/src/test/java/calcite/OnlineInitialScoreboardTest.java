package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.StockLevelRandom;
import calcite.runtime.StockInitialScoreboardData;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary initial scoreboard save cut with preexisting command
 * snapshot retained. No command, viewer or player is admitted here. */
public final class OnlineInitialScoreboardTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static CompoundTag read(Path file)throws Exception{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
        var envelope=(CompoundTag)named.tag();
        check(named.name().isEmpty()&&envelope.children().keySet().equals(Set.of("data","DataVersion"))
                &&new IntTag(MinecraftProtocol.DATA_VERSION).equals(envelope.children().get("DataVersion")),"native scoreboard envelope");
        return (CompoundTag)envelope.children().get("data");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given),temp=Files.createTempDirectory("ordinary-online-initial-scoreboard");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("logs"));
            StockWorldInitializer.createFlat(world,assets,42);
            var file=world.resolve(KEY);
            if(!Files.getFileStore(world).supportsFileAttributeView("unix")
                    ||Files.readAttributes(world,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey()==null){
                System.out.println("initial scoreboard exact physical identity unavailable");return;
            }
            var data=StockInitialScoreboardSaveTest.positive();
            var fields=new LinkedHashMap<String,Tag>();fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));fields.put("data",data);
            byte[] original=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));Files.write(file,original);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
                // Production startup constructs this same existing
                // owner before the ordinary live world is opened.
                StockScoreboardCommands.open(save);
                var board=save.stockScoreboard();var before=board.data();
                save.enableTicketedBootstrap();
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},()->true,true,false,
                        id->StockLevelRandom.dimensionSeed(47,id));
                factory.ordinaryInitialScoreCheckpoint(true);
                try(var owner=factory.open(save,lane)){
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    check(Arrays.equals(original,Files.readAllBytes(file)),"initial scoreboard published during construction");
                    owner.handedMillis(1000);owner.settleBeforeGlobalPhase();owner.tick();
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"ordinary score checkpoint absent");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                    check(read(file).equals(StockInitialScoreboardData.packed(data))&&board.data()==before,
                            "ordinary initial physical order changed the existing logical scoreboard");
                }
                check(save.checkpointDrainedRescue(),"ordinary initial scoreboard intent did not retire");
            }
            var before=Files.readAllBytes(file);var identity=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                check(read(file).equals(StockInitialScoreboardData.packed(data)),"cold packed scoreboard differs");
                var after=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                check(Arrays.equals(before,Files.readAllBytes(file))&&identity.fileKey().equals(after.fileKey())
                        &&identity.lastModifiedTime().equals(after.lastModifiedTime()),"cold packed scoreboard was modified");
            }
            System.out.println("actual ordinary initial dummy scoreboard: 6 objectives/9 fake scores, native physical periodic order, preexisting command snapshot retained, exact cold/retired");
        }finally{try(var walk=Files.walk(temp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
