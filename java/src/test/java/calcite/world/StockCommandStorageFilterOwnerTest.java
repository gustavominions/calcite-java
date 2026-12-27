package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockStoragePathTest;
import calcite.runtime.StockStorageFilterTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.nio.file.*;
import java.util.*;

/** Actual exclusive storage owner, with rescue journal and cold replay. */
public final class StockCommandStorageFilterOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static StockDataCommands commands(Path root,SavedWorldStart owner)throws Exception {
        var c=new StockDataCommands(root);c.bind(owner);return c;
    }
    private static CompoundTag data(StockDataCommands c,String id)throws Exception{
        return c.functionArguments("storage "+id,null,null,List.of()).orElseThrow();
    }
    private static CompoundTag content(StockDataCommands c,String command)throws Exception{
        var out=c.execute(command,4,true).orElseThrow(()->new AssertionError("command refused: "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return tag;
    }
    private static void expect(StockDataCommands c,String command,String key)throws Exception {
        var actual=content(c,command);
        if(!new StringTag(key).equals(actual.children().get("translate")))
            throw new AssertionError(command+" got "+actual);
    }
    private static CompoundTag contents(Path path)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag();
        return (CompoundTag)((CompoundTag)root.children().get("data")).children().get("contents");
    }
    private static RescueJournalFrames.Read journal(Path logs)throws Exception {
        var read=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        if(read.problem()!=null||read.torn()!=0)throw new AssertionError("journal framing");
        return read;
    }
    private static void exact(CompoundTag actual,CompoundTag expected,String label) {
        if(!actual.equals(expected))throw new AssertionError(label+" -> "+CommandSnbtPrefix.print(actual));
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("native-storage-filter-owner");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            Path path=root.resolve(KEY);byte[] finalImage;int batches;
            var source=(CompoundTag)StockStoragePathTest.tag(StockStorageFilterTest.SRC);
            var expected=(CompoundTag)StockStoragePathTest.tag(StockStorageFilterTest.DST);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var c=commands(root,owner);
                owner.rescueTick(100);
                expect(c,"data merge storage fixture:src "+StockStorageFilterTest.SRC,"commands.data.storage.modified");
                owner.rescueTick(101);
                expect(c,"data merge storage fixture:dst "+StockStorageFilterTest.DST,"commands.data.storage.modified");
                batches=journal(logs).batches().size();
                if(batches!=2)throw new AssertionError("setup writes");
                long tick=101;
                for(var row:StockStorageFilterTest.CASES){
                    owner.rescueTick(++tick);
                    var before=expected;
                    byte[] previous=Files.readAllBytes(path);
                    expected=(CompoundTag)StockStoragePathTest.tag(row.after());
                    var feedback=content(c,row.command());
                    if(!new StringTag(row.feedback()).equals(feedback.children().get("translate")))
                        throw new AssertionError(row.command()+" -> "+feedback);
                    if(row.status().contains(":")){
                        var arg=((ListTag)feedback.children().get("with")).elements().getFirst();
                        if(!new StringTag(row.status().split(":",2)[1]).equals(arg))
                            throw new AssertionError(row.command()+" prefix "+arg);
                    }
                    exact(data(c,"fixture:dst"),expected,row.label());
                    exact(data(c,"fixture:src"),source,"source unchanged");
                    var stored=contents(path);
                    exact((CompoundTag)stored.children().get("dst"),expected,row.label()+" saved");
                    exact((CompoundTag)stored.children().get("src"),source,"source saved");
                    var records=journal(logs).batches();
                    if(before.equals(expected)){
                        if(records.size()!=batches||!Arrays.equals(previous,Files.readAllBytes(path)))
                            throw new AssertionError("no-op published "+row.label());
                    }else{
                        if(records.size()!=++batches)throw new AssertionError("missing journal "+row.label());
                        var batch=records.getLast();var record=batch.records().getFirst();
                        if(batch.tick()!=tick||!record.key().equals(KEY)||!Arrays.equals(record.payload(),Files.readAllBytes(path)))
                            throw new AssertionError("wrong durable record "+row.label());
                    }
                }
                for(var row:StockStorageFilterTest.READS){
                    String command="data get storage fixture:dst "+row.path();
                    var reply=content(c,command);
                    if(row.status().startsWith("[")){
                        var values=((ListTag)StockStoragePathTest.tag(row.status())).elements();
                        String key=values.size()==1?"commands.data.storage.query":"commands.data.get.multiple";
                        if(!new StringTag(key).equals(reply.children().get("translate")))
                            throw new AssertionError(command+" -> "+reply);
                        if(values.size()==1){
                            var shown=((ListTag)reply.children().get("with")).elements().getLast();
                            if(!new StringTag(CommandSnbtPrefix.print(values.getFirst())).equals(shown))
                                throw new AssertionError(command+" value "+shown);
                        }
                    }else{
                        var pieces=row.status().split(":",2);
                        if(!new StringTag(pieces[0]).equals(reply.children().get("translate"))
                                ||!new StringTag(pieces[1]).equals(((ListTag)reply.children().get("with")).elements().getFirst()))
                            throw new AssertionError(command+" diagnostic "+reply);
                    }
                }
                byte[] before=Files.readAllBytes(path);
                var function=c.functionArguments("storage fixture:dst","rows[{k:3}]",null,List.of()).orElseThrow();
                exact(function,(CompoundTag)StockStoragePathTest.tag("{k:3,n:12}"),"function arguments uses same match");
                if(c.functionArguments("storage fixture:dst","rows[{k:99}]",null,List.of()).isPresent())
                    throw new AssertionError("missing macro args");
                // The mixed-list port admits this former refusal. Read-only
                // function argument and query calls above still cannot save.
                if(!Arrays.equals(before,Files.readAllBytes(path)))throw new AssertionError("function args saved");
                owner.rescueTick(++tick);
                expect(c,"data modify storage fixture:dst copied append value 'x'","commands.data.storage.modified");
                var fields=new LinkedHashMap<>(expected.children());
                var items=new ArrayList<Tag>();
                for(Tag item:((ListTag)fields.get("copied")).elements())items.add(new CompoundTag(Map.of("",item)));
                items.add(new CompoundTag(Map.of("",new StringTag("x"))));
                fields.put("copied",new ListTag(10,items));expected=new CompoundTag(fields);
                exact(data(c,"fixture:dst"),expected,"mixed filter result");
                exact((CompoundTag)contents(path).children().get("dst"),expected,"mixed filter durable");
                var mixed=journal(logs).batches();
                if(mixed.size()!=++batches||mixed.getLast().tick()!=tick||
                        !Arrays.equals(mixed.getLast().records().getFirst().payload(),Files.readAllBytes(path)))
                    throw new AssertionError("mixed filter journal");
                before=Files.readAllBytes(path);
                expect(c,"data modify storage fixture:dst copied[-1] set value 'x'","commands.data.merge.failed");
                if(!Arrays.equals(before,Files.readAllBytes(path)))throw new AssertionError("mixed no-op saved");
                if(c.execute("data modify storage fixture:dst picked set value 99",1,true).isPresent())
                    throw new AssertionError("permission changed");
                if(journal(logs).batches().size()!=batches)throw new AssertionError("query/failure published");
                finalImage=Files.readAllBytes(path);
            }
            Files.delete(path);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                if(!Arrays.equals(finalImage,Files.readAllBytes(path)))throw new AssertionError("cold replay bytes");
                var c=commands(root,owner);
                exact(data(c,"fixture:dst"),expected,"reopened target");
                exact(data(c,"fixture:src"),source,"reopened source");
            }
            System.out.println("33 actual filter commands plus mixed append, "+batches+" exact durable namespace batches, reads/guards and cold replay passed");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
