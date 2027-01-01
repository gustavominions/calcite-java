package calcite;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.LevelDatFile;
import calcite.world.LevelData;
import calcite.world.SavedWorldStart;
import calcite.world.WorldClockBanks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class StockMetadataCheckpointTest {
    private static final String OVERWORLD="minecraft:overworld";

    public static void main(String[] args)throws Exception{
        Path world=Files.createTempDirectory("calcite-metadata-checkpoint");
        try {
            LevelDatFile.saveCurrent(world,LevelData.parse(new CompoundTag(Map.of("LevelName",new StringTag("checkpoints"),
                    "initialized",new ByteTag((byte)1),"Time",new LongTag(40)))),0);
            var levelFile=world.resolve("level.dat");
            byte[] original=Files.readAllBytes(levelFile);
            Path meta=Files.createDirectories(world.resolve("data/minecraft"));
            writeSettings(meta);
            try(var open=SavedWorldStart.open(world)){
                var save=open.prepareStockClockSave();
                var clocks=save.start().clocks();
                save.checkpoint(640,at(clocks,800),10_000,Difficulty.HARD);
                check(LevelDatFile.readCurrent(world).time()==640,"checkpoint publishes before shutdown");
                check(LevelDatFile.readCurrent(world).difficulty().name().equals("hard"),"checkpoint publishes difficulty");
                check(Arrays.equals(original,Files.readAllBytes(world.resolve("level.dat_old"))),"first checkpoint rotates exact backup");
                byte[] first=Files.readAllBytes(levelFile);
                save.checkpoint(940,at(clocks,1200),20_000,Difficulty.NORMAL);
                check(LevelDatFile.readCurrent(world).difficulty().name().equals("normal"),"reverting difficulty publishes");
                check(Arrays.equals(first,Files.readAllBytes(world.resolve("level.dat_old"))),"next checkpoint uses its own baseline");
                save.flush(971,at(clocks,1240),21_000,Difficulty.NORMAL);
            }

            try(var reopened=SavedWorldStart.open(world)){
                check(reopened.metadata().time()==971,"stopped metadata survives restart");
                var save=reopened.prepareStockClockSave();
                var clocks=save.start().clocks();
                check(clocks.global().clocks().getFirst().totalTicks()==1240,"world clock survives restart");
                save.checkpoint(1250,at(clocks,1500),30_000,Difficulty.HARD);
                byte[] latest=Files.readAllBytes(levelFile);
                Files.write(meta.resolve("world_clocks.dat"),new byte[]{1,2,3});
                try{
                    save.checkpoint(1570,at(clocks,1800),40_000,Difficulty.NORMAL);
                    throw new AssertionError("out-of-band change accepted");
                }catch(IOException expected){
                    check(expected.getMessage().contains("source changed"),"drift refused before any publication");
                }
                check(Arrays.equals(latest,Files.readAllBytes(levelFile)),"refused checkpoint does not rewrite level");
            }
            ordinaryGenerations(Files.createDirectory(world.resolve("deferred")));
            System.out.println("stock metadata checkpoints: rotation, restart and identity-fenced physical generations");
        }finally{
            try(var files=Files.walk(world)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private static void ordinaryGenerations(Path world)throws Exception{
        LevelDatFile.saveCurrent(world,LevelData.parse(new CompoundTag(Map.of("LevelName",new StringTag("deferred"),
                "initialized",new ByteTag((byte)1),"Time",new LongTag(40)))),0);
        writeSettings(Files.createDirectories(world.resolve("data/minecraft")));
        var selected=SavedWorldStart.StockClockSave.OrdinaryOwner.SAVED_DATA;
        var runs=new StockMetadataCheckpoint();
        try(var open=SavedWorldStart.openWithPlayerPoseContinuity(world);
                var lane=java.util.concurrent.Executors.newSingleThreadExecutor()){
            open.enableTicketedBootstrap();
            var clock=open.prepareStockClockSave();var clocks=clock.start().clocks();
            var schedule=open.prepareStockFunctionSchedule();
            var random=open.prepareStockRandomSequences();var watches=open.prepareStockStopwatches();
            StockMetadataCheckpoint.OrdinaryGeneration previous=null;
            for(int ordinal=1;ordinal<=3;ordinal++){
                var level=Files.readAllBytes(world.resolve("level.dat"));
                random.values().draw("fixture:autosave",500);
                check(open.beginStockSavedDataCheckpoint(schedule,random,watches,lane),"live saved data handoff");
                var cut=clock.stageCheckpoint(72,clocks,40_000+ordinal*1000,Difficulty.HARD,null,null);
                try{runs.waitForOwners(cut,SavedWorldStart.StockClockSave.OrdinaryOwner.ENTITY);
                    throw new AssertionError("unselected owner accepted");
                }catch(IllegalStateException expected){check(runs.waitingGeneration()==null,"wrong owner bound");}
                runs.waitForOwners(cut,selected);
                var current=runs.waitingGeneration();
                check(current.cut()==cut&&current.owner()==selected&&current.capturedTick()==72&&current.ordinal()==ordinal,
                        "exact physical cut at repeatable game time");
                lane.submit(()->{}).get();
                // The physical writer alone has not retired its dirty/live owner.
                check(!runs.ownersAccepted(current,lane),"worker completion alone must not admit metadata");
                check(open.collectStockSavedDataCheckpoint(true),"definitive saved data result");
                var equalFields=new StockMetadataCheckpoint.OrdinaryGeneration(current.ordinal(),72,selected,cut);
                for(var stale:new StockMetadataCheckpoint.OrdinaryGeneration[]{previous,equalFields}){
                    check(!runs.ownersAccepted(stale,lane),"stale/equal-fields token enqueued metadata");
                    check(!runs.ownersRefused(stale,new IOException("old owner failed")),"stale/equal-fields token retired live cut");
                }
                check(runs.waitingGeneration()==current&&Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),
                        "live immutable metadata survives stale callbacks");
                if(ordinal==3){
                    check(runs.ownersRefused(current,new IOException("owner refused")),"matching refusal");
                    runs.drain();
                    check(runs.lastAccepted().ordinal()==2&&Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),
                            "refusal cannot create acceptance or replace level");
                }else{
                    check(runs.ownersAccepted(current,lane),"matching handoff");
                    lane.submit(()->{}).get();
                    check(ordinal==1?runs.lastAccepted()==null:runs.lastAccepted().ordinal()==ordinal-1,
                            "accepted ordinal visible before definitive metadata collection");
                    runs.drain();
                    check(runs.lastAccepted().equals(new StockMetadataCheckpoint.AcceptedGeneration(ordinal,72,selected)),
                            "both physical receipts required");
                    check(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat_old"))),"backup belongs to prior generation");
                }
                previous=current;
            }
        }
        try(var cold=SavedWorldStart.open(world)){
            check(cold.metadata().time()==72&&cold.metadata().difficulty().name().equals("hard"),"cold accepted generation");
        }
    }

    private static void writeSettings(Path directory)throws IOException{
        var dimension=new CompoundTag(Map.of("type",new StringTag(OVERWORLD),
                "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat")))));
        var data=new CompoundTag(Map.of("seed",new LongTag(17),"dimensions",new CompoundTag(Map.of(OVERWORLD,dimension))));
        var settings=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(directory.resolve("world_gen_settings.dat")))){
            gzip.write(NbtCodec.writeNamed(new Named("",settings)));
        }
    }

    private static WorldClockBanks at(WorldClockBanks old,long ticks){
        return new WorldClockBanks(old.global().withTime(OVERWORLD,ticks,true),old.overrides());
    }

    private static void check(boolean test,String context){
        if(!test)throw new AssertionError(context);
    }
}
