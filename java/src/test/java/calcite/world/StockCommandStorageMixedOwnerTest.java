package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.nio.file.*;
import java.util.*;

public final class StockCommandStorageMixedOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private record Row(String command,String after,boolean changed){}
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static CompoundTag data(StockDataCommands c,String id)throws Exception{
        return c.functionArguments("storage "+id,null,null,List.of()).orElseThrow();
    }
    private static void run(StockDataCommands c,String command,String key)throws Exception{
        var reply=c.execute(command,4,true).orElseThrow(()->new AssertionError("refused "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(reply.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(tag.children().get("translate"),new StringTag(key));
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("mixed-command-storage-owner");
        var src=(CompoundTag)StockStoragePathTest.tag("{mix:[1,\"text\",{id:1},[5,\"nest\"],[I;2,3]]}");
        var rows=List.of(
            new Row("data modify storage fixture:dst mix append from storage fixture:src mix[]",
                    "{mix:[1,\"text\",{id:1},[5,\"nest\"],[I;2,3]]}",true),
            new Row("data modify storage fixture:dst mix[{id:1}].extra set value 9",
                    "{mix:[1,\"text\",{extra:9,id:1},[5,\"nest\"],[I;2,3]]}",true),
            new Row("data modify storage fixture:dst chosen set from storage fixture:dst mix[-2]",
                    "{chosen:[5,\"nest\"],mix:[1,\"text\",{extra:9,id:1},[5,\"nest\"],[I;2,3]]}",true),
            new Row("data remove storage fixture:dst mix[0]",
                    "{chosen:[5,\"nest\"],mix:[\"text\",{extra:9,id:1},[5,\"nest\"],[I;2,3]]}",true),
            new Row("data modify storage fixture:dst mix[-1] set value {id:2}",
                    "{chosen:[5,\"nest\"],mix:[\"text\",{extra:9,id:1},[5,\"nest\"],{id:2}]}",true),
            new Row("data modify storage fixture:dst mix[] set value 3",
                    "{chosen:[5,\"nest\"],mix:[3,3,3,3]}",true),
            new Row("data merge storage fixture:dst {mix:[3,3,3,3]}",
                    "{chosen:[5,\"nest\"],mix:[3,3,3,3]}",false)
        );
        Path root=Files.createDirectory(scratch.resolve("world"));
        Path logs=Files.createDirectory(scratch.resolve("rescue"));
        SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);int batches=0;
        byte[] finalBytes;CompoundTag expected=null;
        try{
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var c=new StockDataCommands(root);c.bind(owner);
                owner.rescueTick(100);
                run(c,"data merge storage fixture:src "+CommandSnbtPrefix.print(src),"commands.data.storage.modified");batches++;
                int tick=100;
                for(var row:rows){
                    owner.rescueTick(++tick);
                    byte[] before=Files.readAllBytes(file);
                    run(c,row.command(),row.changed()?"commands.data.storage.modified":"commands.data.merge.failed");
                    expected=(CompoundTag)StockStoragePathTest.tag(row.after());
                    eq(data(c,"fixture:dst"),expected);eq(data(c,"fixture:src"),src);
                    byte[] after=Files.readAllBytes(file);
                    var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                    eq(journal.torn(),0);eq(journal.problem(),null);
                    if(row.changed()){
                        eq(journal.batches().size(),++batches);
                        eq(journal.batches().getLast().tick(),(long)tick);
                        eq(journal.batches().getLast().records().getFirst().key(),KEY);
                        eq(Arrays.equals(journal.batches().getLast().records().getFirst().payload(),after),true);
                    }else{
                        eq(journal.batches().size(),batches);eq(Arrays.equals(before,after),true);
                    }
                }
                run(c,"data get storage fixture:dst chosen[1]","commands.data.storage.query");
                run(c,"data get storage fixture:dst chosen[]","commands.data.get.multiple");
                finalBytes=Files.readAllBytes(file);
            }
            Files.delete(file);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                var c=new StockDataCommands(root);c.bind(owner);
                eq(data(c,"fixture:dst"),expected);eq(data(c,"fixture:src"),src);
            }
            System.out.println("mixed source copy, compound filter, nested set, logical remove, homogeneous collapse, no-op and readonly query; "+batches+" exact durable journal batches and cold replay");
        }finally{
            try(var files=Files.walk(scratch)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
    }
}
