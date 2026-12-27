package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockExecuteCommand;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class StockStorageLogicalSharingOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat",M="data modify storage fixture:one ",
            GET="data get storage fixture:one ",OK="commands.data.storage.modified",NO="commands.data.merge.failed",QUERY="commands.data.storage.query";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag wrap(Tag t){return new CompoundTag(Map.of("",t));}
    private static CompoundTag row(int i,int v){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new IntTag(i));fields.put("v",new IntTag(v));fields.put("nested",StockStoragePathTest.tag("[1,\"x\",3L]"));
        return new CompoundTag(fields);
    }
    private static CompoundTag physical(Path file)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        return (CompoundTag)((CompoundTag)data.children().get("contents")).children().get("one");
    }
    private static String key(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static final class Run{
        final SavedWorldStart owner;final StockDataCommands storage;final Path file,journal;
        final MessageDigest digest;int turn,batches;
        Run(SavedWorldStart a,StockDataCommands b,Path f,Path j,MessageDigest d){owner=a;storage=b;file=f;journal=j;digest=d;}
        void command(String cmd,String wanted,boolean changed,Map<String,Tag> expected)throws Exception{
            owner.rescueTick(++turn);byte[] before=Files.readAllBytes(file);
            var packets=cmd.startsWith("execute ")?StockExecuteCommand.execute(cmd,4,true,null,List.of(),null,null,storage,
                    (nested,who,players)->{throw new AssertionError("unapproved dispatch "+nested);}).orElseThrow()
                    :storage.execute(cmd,4,true).orElseThrow();
            eq(packets.size(),1);eq(key(packets.getFirst()),wanted);byte[] after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),!changed);if(changed)batches++;
            eq(physical(file),new CompoundTag(expected));digest.update(after);
            if(Files.exists(journal)){
                var frames=RescueJournalFrames.read(Files.readAllBytes(journal));
                eq(frames.problem(),null);eq(frames.torn(),0);eq(frames.batches().size(),batches);
                if(batches>0)eq(Arrays.equals(frames.batches().getLast().records().getFirst().payload(),after),true);
            }else eq(batches,0);
        }
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("storage-logical-sharing-owner");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(world);
            var rescue=Files.createDirectory(scratch.resolve("rescue"));Path file=world.resolve(KEY),journal=rescue.resolve("journal-1.bin");
            var raw=new ArrayList<Tag>(4096);
            for(int i=0;i<4096;i++)raw.add(switch(i&3){
                case 0->wrap(new IntTag(i));case 1->wrap(new StringTag("s"+i));case 2->row(i,i);
                default->wrap(new CompoundTag(Map.of("",new IntTag(i))));
            });
            var expected=new LinkedHashMap<String,Tag>();expected.put("rows",new ListTag(10,raw));
            expected.put("small",StockStoragePathTest.tag("[1,\"x\",2L]"));expected.put("two",new IntTag(2));
            var ordinary=(CompoundTag)StockStoragePathTest.tag("{a:1}");
            expected.put("odd",new ListTag(10,List.of(wrap(ordinary),wrap(new IntTag(2)))));
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),
                    new CompoundTag(Map.of("contents",new CompoundTag(Map.of("one",new CompoundTag(expected))))),ignored->{});
            var digest=MessageDigest.getInstance("SHA-256");int count,batches;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var storage=new StockDataCommands(world);storage.bind(owner);var run=new Run(owner,storage,file,journal,digest);
                run.command(GET+"rows[4000]",QUERY,false,expected);
                run.command(GET+"rows[{id:4002}].nested[1]",QUERY,false,expected);
                raw.set(4000,wrap(new LongTag(777)));expected.put("rows",new ListTag(10,raw));
                run.command(M+"rows[4000] set value 777L",OK,true,expected);
                run.command(M+"rows[4000] set value 777L",NO,false,expected);
                raw.set(2,row(2,9));expected.put("rows",new ListTag(10,raw));
                run.command(M+"rows[{id:2}].v set value 9",OK,true,expected);
                run.command(M+"rows[{id:6}] merge value {nested:[1,\"x\",3L]}",NO,false,expected);
                raw.removeLast();expected.put("rows",new ListTag(10,raw));
                run.command("data remove storage fixture:one rows[-1]",OK,true,expected);
                expected.put("small",new ListTag(3,List.of(new IntTag(5),new IntTag(5),new IntTag(5))));
                run.command(M+"small[] set value 5",OK,true,expected);
                run.command(M+"odd[1] set value 2",NO,false,expected);
                expected.put("odd",new ListTag(10,List.of(ordinary,wrap(new IntTag(2)))));
                run.command("execute store result storage fixture:one odd[1] int 1 run data get storage fixture:one two",QUERY,true,expected);
                run.command(M+"rows[{id:14}].missing[0].child set value 1","arguments.nbtpath.nothing_found",false,expected);
                raw.add(wrap(new ByteTag((byte)7)));expected.put("rows",new ListTag(10,raw));
                run.command(M+"rows append value 7b",OK,true,expected);
                count=run.turn;batches=run.batches;
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                eq(physical(file),new CompoundTag(expected));
                var storage=new StockDataCommands(world);storage.bind(cold);eq(storage.execute(GET+"rows[-1]",4,true).isPresent(),true);
            }
            System.out.println(count+" large mixed-list storage commands, "+batches+" exact physical journal batches + cold reopen; digest "+HexFormat.of().formatHex(digest.digest()));
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
