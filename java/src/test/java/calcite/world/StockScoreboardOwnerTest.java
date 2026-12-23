package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockDataCommands;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets;
import calcite.wire.ScalarItemStacks;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class StockScoreboardOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);
    private static final Tag TEAMS=new ListTag(10,List.of(new CompoundTag(Map.of(
            "Name",new StringTag("keepers"),"TeamColor",new StringTag("black"),
            "Players",new ListTag(8,List.of(new StringTag("peer")))))));
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){packets.addAll(bodies);}
    }
    private static final Access ACCESS=new Access();
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("calcite-scoreboard-owner");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            var path=root.resolve(KEY);
            write(path,new CompoundTag(Map.of("Teams",TEAMS,"fixture",new StringTag("kept"))));
            byte[] finalImage;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var cmds=StockScoreboardCommands.open(world);
                assert cmds.locatorTeamColor("peer")==0x303030;
                world.rescueTick(80);
                run(cmds,"scoreboard objectives add points dummy");
                var first=read(logs).batches();
                assert first.size()==1:"scoreboard command write has no rescue witness";
                assert first.getFirst().tick()==80;
                byte[] bytes=Files.readAllBytes(path);
                assert first.getFirst().records().size()==1;
                assert first.getFirst().records().getFirst().key().equals(KEY);
                assert Arrays.equals(first.getFirst().records().getFirst().payload(),bytes);
                verifyUnknown(path);
                world.rescueTick(81);
                run(cmds,"scoreboard players set peer points 7");
                run(cmds,"scoreboard objectives setdisplay sidebar points");
                assert score(cmds)==7;
                bytes=Files.readAllBytes(path);
                Files.setLastModifiedTime(path,STAMP);
                int batches=read(logs).batches().size();
                assert batches==3;
                run(cmds,"scoreboard players set peer points 7");
                assert Files.getLastModifiedTime(path).equals(STAMP)&&Arrays.equals(bytes,Files.readAllBytes(path));
                assert read(logs).batches().size()==batches;
                readOnly(cmds,path,logs,bytes,batches);
                world.rescueTick(82);
                run(cmds,"scoreboard players add peer points 2");
                assert score(cmds)==9;
                finalImage=Files.readAllBytes(path);
                var finalBatch=read(logs).batches().getLast();
                assert finalBatch.tick()==82&&Arrays.equals(finalBatch.records().getFirst().payload(),finalImage);
                verifyUnknown(path);
            }
            Files.delete(path);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var cmds=StockScoreboardCommands.open(world);
                assert Arrays.equals(finalImage,Files.readAllBytes(path))&&score(cmds)==9;
                verifyUnknown(path);
                world.rescueTick(83);
                run(cmds,"scoreboard players remove peer points 1");
                assert score(cmds)==8;
            }
            stale(root,path);
            startup(scratch);
            System.out.println("StockScoreboardOwnerTest: actual objectives/score commands, exact current-tick journal and cold replay, preserved envelope/team, no-op and rollback on readonly/stale; startup bind without early save");
        }finally{try(var files=Files.walk(scratch)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void startup(Path scratch)throws Exception{
        var root=Files.createDirectory(scratch.resolve("uninitialized"));
        SavedWorldStartTest.setUp(root);
        var level=LevelDatFile.readCurrent(root);
        LevelDatFile.saveCurrent(root,new LevelData(level.name(),level.gameType(),level.difficulty(),level.allowCommands(),level.time(),
                level.spawn(),false,level.brands(),level.modded(),level.removedFeatures(),level.versionHistory(),
                level.player(),level.packs(),level.features()),System.currentTimeMillis());
        // Native debug startup avoids generation and exercises the real level.dat startup publication.
        var settings=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(settings);
        var old=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(old.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put("minecraft:overworld",new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),
                "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:debug"))))));
        fields.put("dimensions",new CompoundTag(dims));
        WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
        try(var world=SavedWorldStart.openForStockStartup(root,null,null,0)){
            var scores=StockScoreboardCommands.open(world);
            var storage=new StockDataCommands(root);storage.bind(world);
            try{run(scores,"scoreboard objectives add early dummy");throw new AssertionError("uninitialized world accepted mutation");}
            catch(IOException expected){}
            assert !Files.exists(root.resolve(KEY));
            world.initializeStockSpawn(null,null,null,null,null);
            assert world.metadata().initialized();
            run(scores,"scoreboard objectives add early dummy");
            assert Files.isRegularFile(root.resolve(KEY));
            assert storage.execute("data merge storage fixture:startup {ok:1}",4,true).isPresent();
        }
    }
    private static void stale(Path root,Path path)throws Exception{
        try(var world=SavedWorldStart.open(root)){
            var cmds=StockScoreboardCommands.open(world);
            assert score(cmds)==8;
            var image=WorldTimeFiles.Image.capture(path);
            var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
            var fields=new LinkedHashMap<>(prior.children());fields.put("outside",new IntTag(19));
            byte[] external=WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{}).bytes();
            ACCESS.packets.clear();
            try{run(cmds,"scoreboard players set peer points 41");throw new AssertionError("stale source overwritten");}
            catch(IOException expected){}
            assert Arrays.equals(external,Files.readAllBytes(path))&&score(cmds)==8;
            assert ACCESS.packets.isEmpty():"failed mutation leaked to clients";
        }
    }
    private static void readOnly(StockScoreboardCommands cmds,Path path,Path logs,byte[] before,int batches)throws Exception{
        if(!Files.getFileStore(path).supportsFileAttributeView("posix"))return;
        var perms=Files.getPosixFilePermissions(path);
        try{
            Files.setPosixFilePermissions(path,Set.of(PosixFilePermission.OWNER_READ));
            if(Files.isWritable(path))return;
            ACCESS.packets.clear();
            try{run(cmds,"scoreboard players set peer points 11");throw new AssertionError("readonly score accepted");}
            catch(IOException expected){}
            assert Arrays.equals(before,Files.readAllBytes(path))&&read(logs).batches().size()==batches;
            assert score(cmds)==7&&ACCESS.packets.isEmpty():"unsaved mutation escaped";
            System.out.println("actual readonly scoreboard preserved before journal");
        }finally{Files.setPosixFilePermissions(path,perms);}
    }
    private static void run(StockScoreboardCommands cmds,String command)throws IOException{
        if(cmds.execute(command,4,true,null,List.of(),ACCESS).isEmpty())throw new AssertionError("not admitted: "+command);
    }
    private static int score(StockScoreboardCommands cmds)throws IOException{
        for(var raw:cmds.snapshot()){
            if(PlayScoreboardPackets.decode(raw) instanceof PlayScoreboardPackets.SetScore row
                    &&row.holder().equals("peer")&&row.objective().equals("points"))return row.score();
        }
        throw new AssertionError("scoreboard snapshot lost score");
    }
    private static void write(Path path,CompoundTag data)throws IOException{
        var envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",data,"fixture_root",new StringTag("outer")));
        try(var stream=new GZIPOutputStream(Files.newOutputStream(path))){
            stream.write(NbtCodec.writeNamed(new Named("fixture",envelope)));
        }
    }
    private static void verifyUnknown(Path path)throws IOException{
        var document=WorldTimeFiles.document(WorldTimeFiles.Image.capture(path));
        var root=(CompoundTag)document.tag();
        assert document.name().equals("fixture")&&root.children().get("fixture_root").equals(new StringTag("outer"));
        var data=(CompoundTag)root.children().get("data");
        assert data.children().get("Teams").equals(TEAMS)&&data.children().get("fixture").equals(new StringTag("kept"));
    }
    private static RescueJournalFrames.Read read(Path logs)throws IOException{
        var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert journal.problem()==null&&journal.torn()==0;return journal;
    }
}
