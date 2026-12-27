package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.nio.file.*;
import java.util.*;

/** Native data_sources(Text) / cut_text, actual saved storage + journal owner. */
public final class StockCommandStorageStringOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static final String PREFIX="data modify storage fixture:dst ";
    private record Row(String field,String action,String source,Tag value){}
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static Tag tag(String raw){return StockStoragePathTest.tag(raw);}
    private static CompoundTag reply(StockDataCommands c,String line,String key)throws Exception{
        var packets=c.execute(line,4,true).orElseThrow(()->new AssertionError("refused "+line));
        var body=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(body.children().get("extra") instanceof ListTag extra)body=(CompoundTag)extra.elements().getFirst();
        eq(body.children().get("translate"),new StringTag(key));
        return body;
    }
    private static List<Tag> args(CompoundTag reply){
        if(!(reply.children().get("with") instanceof ListTag list))return List.of();
        return list.elements().stream().map(t->t instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey("")?
                c.children().get(""):t).toList();
    }
    private static CompoundTag data(StockDataCommands c,String id)throws Exception{
        return c.functionArguments("storage "+id,null,null,List.of()).orElseThrow();
    }
    private static RescueJournalFrames.Read journal(Path logs)throws Exception{
        var read=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        eq(read.problem(),null);eq(read.torn(),0);return read;
    }

    public static void main(String[]args)throws Exception{
        var base=Files.createTempDirectory("storage-native-string-");
        var src=(CompoundTag)tag("{text:\"A😀B\",plain:\"hello world\",nums:[12b,-34s,99,7L,1.5f,2.5d],mixed:[1,\"hi\",{k:1}],arr:[I;1,2]}");
        var dst=(CompoundTag)tag("{emptyI:[I;],emptyB:[B;],emptyL:[L;],nonempty:[I;1,2]}");
        var fields=new LinkedHashMap<>(dst.children());
        var rows=List.of(
                new Row("middle","set","text 1 -1",new StringTag("😀")),
                new Row("end","set","text -1",new StringTag("B")),
                new Row("start","set","plain 0 5",new StringTag("hello")),
                new Row("empty","set","text 2 2",new StringTag("")),
                new Row("full","set","plain",new StringTag("hello world")),
                new Row("nums","append","nums[]",tag("[\"12b\",\"-34s\",\"99\",\"7L\",\"1.5f\",\"2.5d\"]")),
                new Row("last","set","nums[]",new StringTag("2.5d")),
                new Row("firstChars","append","nums[] 0 1",tag("[\"1\",\"-\",\"9\",\"7\",\"1\",\"2\"]")),
                new Row("surrogate","set","text 1 2",new StringTag(new String(new char[]{(char)0xd83d})))
        );
        Path root=Files.createDirectory(base.resolve("world")),logs=Files.createDirectory(base.resolve("rescue"));
        SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);byte[] finalBytes;
        int batches=0,tick=100,errors=0;
        try{
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var c=new StockDataCommands(root);c.bind(owner);
                owner.rescueTick(tick++);
                reply(c,"data merge storage fixture:src "+CommandSnbtPrefix.print(src),"commands.data.storage.modified");batches++;
                owner.rescueTick(tick++);
                reply(c,"data merge storage fixture:dst "+CommandSnbtPrefix.print(dst),"commands.data.storage.modified");batches++;
                for(var row:rows){
                    owner.rescueTick(tick++);
                    reply(c,PREFIX+row.field()+" "+row.action()+" string storage fixture:src "+row.source(),"commands.data.storage.modified");
                    fields.put(row.field(),row.value());
                    eq(data(c,"fixture:dst"),new CompoundTag(fields));eq(data(c,"fixture:src"),src);
                    var latest=journal(logs).batches();eq(latest.size(),++batches);eq(latest.getLast().tick(),(long)(tick-1));
                    eq(Arrays.equals(Files.readAllBytes(file),latest.getLast().records().getFirst().payload()),true);
                }
                byte[] before=Files.readAllBytes(file);
                for(var a:List.of(new int[]{-9,0,-5,0},new int[]{3,2,3,2},new int[]{0,10,0,10})){
                    owner.rescueTick(tick++);
                    var error=reply(c,PREFIX+"untouched append string storage fixture:src text "+a[0]+" "+a[1],
                            "commands.data.modify.invalid_substring");
                    eq(args(error),List.of(new IntTag(a[2]),new IntTag(a[3])));errors++;
                }
                for(String source:List.of("mixed[]","arr","nums","")){
                    owner.rescueTick(tick++);
                    var command=PREFIX+"untouched append string storage fixture:src"+(source.isEmpty()?"":" "+source);
                    reply(c,command,"commands.data.modify.expected_value");errors++;
                }
                reply(c,PREFIX+"untouched set string storage fixture:src absent","arguments.nbtpath.nothing_found");errors++;
                reply(c,PREFIX+"untouched merge string storage fixture:src plain","commands.data.modify.expected_object");errors++;
                // Native AllElements on an empty primitive array reports one
                // even if no nonnumber can be inserted. Success is observable,
                // but the safe durable owner has no changed bytes to publish.
                for(String field:List.of("emptyI","emptyB","emptyL")){
                    owner.rescueTick(tick++);
                    reply(c,PREFIX+field+"[] set value 'bad'","commands.data.storage.modified");
                }
                // Keep Java's existing durable-first rollback for the native
                // unsaved partial clear of a nonempty primitive array.
                reply(c,PREFIX+"nonempty[] set value 'bad'","commands.data.merge.failed");
                reply(c,PREFIX+"middle set string storage fixture:src text 1 -1","commands.data.merge.failed");
                eq(c.execute(PREFIX+"untouched set string storage fixture:src plain",1,true).isEmpty(),true);
                eq(journal(logs).batches().size(),batches);eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                eq(data(c,"fixture:dst"),new CompoundTag(fields));eq(data(c,"fixture:src"),src);
                finalBytes=Files.readAllBytes(file);
            }
            Files.delete(file);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                var c=new StockDataCommands(root);c.bind(owner);
                eq(data(c,"fixture:dst"),new CompoundTag(fields));eq(data(c,"fixture:src"),src);
            }
            System.out.println(rows.size()+" actual UTF-16/scalar string sources, "+errors+" exact errors, three empty-array success-no-save controls, "+batches+" durable journal batches and cold replay");
        }finally{
            try(var files=Files.walk(base)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
