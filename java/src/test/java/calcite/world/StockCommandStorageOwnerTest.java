package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

public final class StockCommandStorageOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);
    private static final CompoundTag ARGS=new CompoundTag(Map.of("nested",new CompoundTag(Map.of("amount",new IntTag(7)))));
    private static final CompoundTag OTHER=new CompoundTag(Map.of("kept",new StringTag("sibling")));

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("calcite-command-storage-owner");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            var path=root.resolve(KEY);
            byte[] finalImage;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var cmds=bound(root,world);
                run(cmds,"data get storage unseen:missing");
                assert !Files.exists(root.resolve("data/unseen")):"read created an empty namespace";
                world.rescueTick(71);
                run(cmds,"data merge storage fixture:args {nested:{amount:7}}");
                assert args(cmds,"fixture:args").equals(ARGS);
                assert cmds.functionArguments("storage fixture:args","nested",null,List.of()).orElseThrow()
                        .equals(new CompoundTag(Map.of("amount",new IntTag(7))));
                var first=Files.readAllBytes(path);
                var firstBatch=read(logs).batches();
                assert firstBatch.size()==1:"actual command storage mutation has no rescue witness";
                assert firstBatch.getFirst().tick()==71;
                var row=firstBatch.getFirst().records().getFirst();
                assert row.key().equals(KEY)&&Arrays.equals(row.payload(),first);
                Files.setLastModifiedTime(path,STAMP);
                run(cmds,"data merge storage fixture:args {nested:{amount:7}}");
                assert Files.getLastModifiedTime(path).equals(STAMP)&&Arrays.equals(first,Files.readAllBytes(path));
                assert read(logs).batches().size()==1;
                readOnly(cmds,path,logs,first);
                world.rescueTick(72);
                run(cmds,"data merge storage fixture:other {kept:'sibling'}");
                assert args(cmds,"fixture:other").equals(OTHER)&&args(cmds,"fixture:args").equals(ARGS);
                finalImage=Files.readAllBytes(path);
                var latest=read(logs).batches();
                assert latest.size()==2&&latest.getLast().tick()==72;
                assert Arrays.equals(latest.getLast().records().getFirst().payload(),finalImage);
            }
            Files.delete(path);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var cmds=bound(root,world);
                assert Arrays.equals(finalImage,Files.readAllBytes(path));
                assert args(cmds,"fixture:args").equals(ARGS)&&args(cmds,"fixture:other").equals(OTHER);
                world.rescueTick(73);
                run(cmds,"data remove storage fixture:args nested");
                assert args(cmds,"fixture:args").children().isEmpty();
                assert args(cmds,"fixture:other").equals(OTHER);
                assert !contents(path).children().containsKey("args")&&contents(path).children().get("other").equals(OTHER);
            }
            staleAndUnsupported(root,path);
            System.out.println("StockCommandStorageOwnerTest: live data commands and macro compound, exact namespace journal/cold replay, non-creating read, readonly/stale preservation");
        }finally{try(var files=Files.walk(scratch)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static void freshness(StockDataCommands cmds,Path root)throws Exception{
        // Absence is a captured namespace state, not permission to overwrite a
        // file that appeared externally after the first missing lookup.
        assert args(cmds,"newnamespace:key").children().isEmpty();
        var file=root.resolve("data/newnamespace/command_storage.dat");
        var external=WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),payload(Map.of("external",OTHER)),ignored->{}).bytes();
        try{run(cmds,"data merge storage newnamespace:key {fresh:1}");throw new AssertionError("missing namespace created over external file");}
        catch(IOException expected){assert Arrays.equals(external,Files.readAllBytes(file));}
    }

    private static void staleAndUnsupported(Path root,Path original)throws Exception{
        try(var world=SavedWorldStart.open(root)){
            var cmds=bound(root,world);
            assert args(cmds,"fixture:other").equals(OTHER);
            var outside=WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(original),payload(Map.of("outside",ARGS)),ignored->{}).bytes();
            try{run(cmds,"data merge storage fixture:other {added:1}");throw new AssertionError("stale namespace was overwritten");}
            catch(IOException expected){assert Arrays.equals(outside,Files.readAllBytes(original));}
            freshness(cmds,root);
            var malformed=root.resolve("data/malformed/command_storage.dat");
            var invalid=WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(malformed),
                    new CompoundTag(Map.of("contents",new CompoundTag(Map.of("bad",new IntTag(7))))),ignored->{}).bytes();
            try{run(cmds,"data merge storage malformed:new {kept:1}");throw new AssertionError("malformed namespace overwritten");}
            catch(IOException expected){assert Arrays.equals(invalid,Files.readAllBytes(malformed));}
        }
    }

    private static void readOnly(StockDataCommands cmds,Path path,Path logs,byte[] before)throws Exception{
        if(!Files.getFileStore(path).supportsFileAttributeView("posix"))return;
        var perms=Files.getPosixFilePermissions(path);
        try{
            Files.setPosixFilePermissions(path,Set.of(PosixFilePermission.OWNER_READ));
            if(Files.isWritable(path))return;
            try{run(cmds,"data merge storage fixture:args {attempt:1}");throw new AssertionError("readonly namespace mutation accepted");}
            catch(IOException expected){}
            assert Arrays.equals(before,Files.readAllBytes(path));
            assert args(cmds,"fixture:args").equals(ARGS)&&read(logs).batches().size()==1;
            System.out.println("actual readonly command namespace preserved before journal");
        }finally{Files.setPosixFilePermissions(path,perms);}
    }

    private static StockDataCommands bound(Path root,SavedWorldStart world)throws IOException{
        var commands=new StockDataCommands(root);
        commands.bind(world);return commands;
    }
    private static CompoundTag args(StockDataCommands cmds,String id)throws IOException{
        return cmds.functionArguments("storage "+id,null,null,List.of()).orElseThrow();
    }
    private static void run(StockDataCommands commands,String command)throws IOException{
        if(commands.execute(command,4,true).isEmpty())throw new AssertionError("command not admitted: "+command);
    }
    private static CompoundTag payload(Map<String,Tag> contents){return new CompoundTag(Map.of("contents",new CompoundTag(contents)));}
    private static CompoundTag contents(Path file)throws IOException{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        return (CompoundTag)((CompoundTag)root.children().get("data")).children().get("contents");
    }
    private static RescueJournalFrames.Read read(Path logs)throws IOException{
        var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert journal.problem()==null&&journal.torn()==0;return journal;
    }
}
