package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockNbtPretty;
import calcite.runtime.StockNbtPrettyTest;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.nio.file.*;
import java.util.*;

public final class StockCommandStoragePrettyOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static CompoundTag feedback(StockDataCommands c,String command,String key)throws Exception{
        var response=c.execute(command,4,true).orElseThrow(()->new AssertionError("refused "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(response.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(tag.children().get("translate"),new StringTag(key));return tag;
    }
    private static List<Tag> args(CompoundTag tag){
        return ((ListTag)tag.children().get("with")).elements().stream().map(t->t instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey("")?c.children().get(""):t).toList();
    }
    private static void scaled(StockDataCommands c,String field,String raw,String fixed,int value)throws Exception{
        var result=feedback(c,"data get storage fixture:one "+field+" "+raw,"commands.data.storage.get");
        eq(args(result),List.of(new StringTag(field),new StringTag("fixture:one"),new StringTag(fixed),new IntTag(value)));
    }
    private static Map<?,?> loaded(SavedWorldStart.StockCommandStorage owner)throws Exception{
        var f=owner.getClass().getDeclaredField("namespaces");f.setAccessible(true);return (Map<?,?>)f.get(owner);
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("storage-pretty-owner-");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(root);
            var logs=Files.createDirectory(scratch.resolve("rescue"));Path file=root.resolve(KEY);
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("mixed",StockStoragePathTest.tag("[\"x\",3s,{a:1b}]"));
            fields.put("num",new DoubleTag(-1.25));
            fields.put("nan",new DoubleTag(Double.NaN));
            fields.put("inf",new DoubleTag(Double.POSITIVE_INFINITY));
            fields.put("huge",new LongTag(Long.MAX_VALUE));
            fields.put("text",new StringTag("word"));
            var source=new CompoundTag(fields);
            var rows=new CompoundTag(Map.of("contents",new CompoundTag(Map.of("one",source))));
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),rows,ignored->{});
            byte[] before=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var c=new StockDataCommands(root);c.bind(owner);
                var rich=args(feedback(c,"data get storage fixture:one mixed","commands.data.storage.query")).getLast();
                eq(rich,StockNbtPretty.render(fields.get("mixed")));
                eq(StockNbtPrettyTest.shown(rich),"[\"green(x)\", gold(3)red(s), {aqua(a): gold(1)red(b)}]");
                scaled(c,"num","2","2.00",-3);
                scaled(c,"num","-0.004","-0.00",0);
                scaled(c,"nan","2","2.00",0);
                scaled(c,"inf","-1","-1.00",Integer.MIN_VALUE);
                scaled(c,"huge","2","2.00",Integer.MAX_VALUE);
                feedback(c,"data get storage fixture:one text 2","commands.data.get.invalid");
                var namespaces=loaded(owner.stockCommandStorage(root));
                eq(Set.copyOf(namespaces.keySet()),Set.of("fixture"));
                feedback(c,"data modify storage untouched:dst field set from storage absent:src missing",
                        "arguments.nbtpath.nothing_found");
                eq(Set.copyOf(namespaces.keySet()),Set.of("fixture","absent"));
                feedback(c,"data modify storage other:dst field set string storage fixture:one mixed",
                        "commands.data.modify.expected_value");
                eq(Set.copyOf(namespaces.keySet()),Set.of("fixture","absent"));
                eq(Files.exists(root.resolve("data/untouched/command_storage.dat")),false);
                eq(Files.exists(root.resolve("data/other/command_storage.dat")),false);
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                Path journal=logs.resolve("journal-1.bin");
                if(Files.exists(journal))eq(RescueJournalFrames.read(Files.readAllBytes(journal)).batches().size(),0);
            }
            System.out.println("actual rich storage query, fixed scale and NaN/saturation, source-before-target lazy cut; readonly bytes unchanged");
        }finally{
            try(var files=Files.walk(scratch)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
    }
}
