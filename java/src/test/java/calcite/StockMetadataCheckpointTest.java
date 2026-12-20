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
        var interval=new StockMetadataCheckpoint();
        for(int i=1;i<6000;i++)check(!interval.due(20,false),"early default checkpoint");
        check(interval.due(20,false),"default checkpoint at tick 6000");
        for(int i=1;i<300;i++)check(!interval.due(1,false),"shorter rate deadline");
        check(!interval.due(1,true),"do not publish at a sprint deadline");
        check(interval.due(1,false),"publish once regular pacing returns");

        var sameTick=new StockMetadataCheckpoint();
        sameTick.rateChanged(1);
        sameTick.rateChanged(20);
        for(int i=1;i<300;i++)check(!sameTick.due(20,false),"rate increases do not stretch the current deadline");
        check(sameTick.due(20,false),"first rate edit shortened this tick's deadline");
        check(!sameTick.due(20,false),"next checkpoint uses the new rate");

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
            System.out.println("stock metadata checkpoints: ordinary cadence, verified rotation and restart");
        }finally{
            try(var files=Files.walk(world)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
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
