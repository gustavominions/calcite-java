package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

public final class GroupedSavedDataFenceTest {
    private static final String CLOCK="data/minecraft/world_clocks.dat";
    private static final String OVERWORLD="minecraft:overworld";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("calcite-grouped-saved-data");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            var clock=root.resolve(CLOCK);
            byte[] oldClock=Files.readAllBytes(clock),oldLevel=Files.readAllBytes(root.resolve("level.dat"));
            byte[] oldBackup=bytes(root.resolve("level.dat_old"));
            byte[] savedClock,savedLevel;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var plan=world.prepareStockClockSave();
                var start=plan.start();
                var next=start.clocks().tick(true,true);
                long time=start.metadata().time()+1;
                if(Files.getFileStore(clock).supportsFileAttributeView("posix")){
                    var permissions=Files.getPosixFilePermissions(clock);
                    try{
                        Files.setPosixFilePermissions(clock,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(clock)){
                            try{plan.checkpoint(time,next,30001,null);throw new AssertionError("readonly saved-data group was published");}
                            catch(IOException expected){}
                            assert Arrays.equals(oldLevel,bytes(root.resolve("level.dat")));
                            assert Arrays.equals(oldBackup,bytes(root.resolve("level.dat_old")));
                            assert Arrays.equals(oldClock,Files.readAllBytes(clock));
                            assert read(logs).batches().isEmpty();
                            System.out.println("actual read-only grouped saved-data refusal verified before primary writes");
                        }
                    }finally{Files.setPosixFilePermissions(clock,permissions);}
                }
                world.rescueTick(time);
                plan.checkpoint(time,next,30002,null);
                savedClock=Files.readAllBytes(clock);
                assert !Arrays.equals(oldClock,savedClock);
                var timeline=read(logs);
                assert timeline.batches().size()==1;
                var clockRecord=timeline.batches().getFirst().records().stream().filter(r->r.key().equals(CLOCK)).findFirst().orElseThrow();
                assert Arrays.equals(clockRecord.payload(),savedClock);
                // Dirty does not mean physically different. The level must still
                // rotate its backup, while this saved-data file is an exact no-op.
                Files.setLastModifiedTime(clock,STAMP);
                var current=next.global().clocks().stream().filter(c->c.name().equals(OVERWORLD)).findFirst().orElseThrow();
                var redirtied=new WorldClockBanks(next.global().withTime(OVERWORLD,current.totalTicks(),false),next.overrides());
                byte[] levelBefore=Files.readAllBytes(root.resolve("level.dat"));
                world.rescueTick(time+1);
                plan.checkpoint(time+1,redirtied,30003,null);
                assert Files.getLastModifiedTime(clock).equals(STAMP):"dirty equal grouped clock was rewritten";
                assert Arrays.equals(savedClock,Files.readAllBytes(clock));
                assert Arrays.equals(levelBefore,Files.readAllBytes(root.resolve("level.dat_old")));
                var batches=read(logs).batches();
                assert batches.size()==2&&batches.getLast().records().stream().noneMatch(r->r.key().equals(CLOCK));
                savedLevel=Files.readAllBytes(root.resolve("level.dat"));
            }
            Files.write(clock,oldClock);Files.write(root.resolve("level.dat"),oldLevel);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(savedClock,Files.readAllBytes(clock));
                assert Arrays.equals(savedLevel,Files.readAllBytes(root.resolve("level.dat")));
                staleDuringWitness(root,world,clock);
            }
            System.out.println("GroupedSavedDataFenceTest: actual grouped world save preflight, dirty no-op, exact level backup and cold journal restore, stale witness");
        }finally{try(var files=Files.walk(scratch)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static void staleDuringWitness(Path root,SavedWorldStart owner,Path clock)throws Exception{
        var originalLevel=Files.readAllBytes(root.resolve("level.dat"));
        var originalBackup=Files.readAllBytes(root.resolve("level.dat_old"));
        var all=owner.stockClockStart().clocks();
        var external=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",all.global().withTime(OVERWORLD,99999,true).pack())))));
        var source=new WorldTimeFiles.StockSources(WorldTimeFiles.Sources.capture(root,clock),Map.of(),
                WorldTimeFiles.Image.capture(root.resolve("data/minecraft/weather.dat")),
                WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")));
        var next=all.tick(true,true);
        try{
            WorldTimeFiles.writeStock(source,owner.metadata().time()+1,next,null,null,null,null,null,
                    40000,null,()->{},ignored->{},staged->Files.write(clock,external));
            throw new AssertionError("group replaced data changed during witness");
        }catch(IOException expected){
            assert Arrays.equals(external,Files.readAllBytes(clock));
            assert Arrays.equals(originalLevel,Files.readAllBytes(root.resolve("level.dat")));
            assert Arrays.equals(originalBackup,Files.readAllBytes(root.resolve("level.dat_old")));
        }
        try(var paths=Files.walk(root)){assert paths.noneMatch(p->p.getFileName().toString().startsWith(".calcite-time-"));}
    }

    private static byte[] bytes(Path file)throws IOException{return Files.exists(file)?Files.readAllBytes(file):null;}
    private static RescueJournalFrames.Read read(Path logs)throws IOException{
        var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert journal.problem()==null&&journal.torn()==0;return journal;
    }
}
