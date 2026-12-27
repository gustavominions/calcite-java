package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import java.nio.file.*;
import java.util.*;

/** Actual exclusive storage owner, with rescue journal and cold replay. */
public final class StockCommandStorageNativeOwnerTest {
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
        var scratch=Files.createTempDirectory("native-storage-path-owner");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            Path path=root.resolve(KEY);byte[] finalImage;int batches;
            var source=(CompoundTag)StockStoragePathTest.tag(StockStoragePathTest.SRC);
            var expected=(CompoundTag)StockStoragePathTest.tag(StockStoragePathTest.DST);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var c=commands(root,owner);
                owner.rescueTick(100);
                expect(c,"data merge storage fixture:src "+StockStoragePathTest.SRC,"commands.data.storage.modified");
                owner.rescueTick(101);
                expect(c,"data merge storage fixture:dst "+StockStoragePathTest.DST,"commands.data.storage.modified");
                batches=journal(logs).batches().size();
                if(batches!=2)throw new AssertionError("setup writes");
                long tick=101;
                for(var row:StockStoragePathTest.CASES){
                    owner.rescueTick(++tick);
                    var before=expected;
                    byte[] previous=Files.readAllBytes(path);
                    expected=(CompoundTag)StockStoragePathTest.tag(row.after());
                    expect(c,row.command(),row.feedback());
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
                expect(c,"data get storage fixture:dst ints[]","commands.data.get.multiple");
                var numeric=content(c,"data get storage fixture:dst bytes[0] 2");
                if(!new StringTag("commands.data.storage.get").equals(numeric.children().get("translate")))
                    throw new AssertionError(numeric);
                var last=((ListTag)numeric.children().get("with")).elements().getLast();
                if(last instanceof CompoundTag wrapper&&wrapper.children().containsKey(""))last=wrapper.children().get("");
                if(!new IntTag(-256).equals(last))throw new AssertionError("numeric array scale "+last);
                // Mixed LIST is now a native logical list, not an unsupported
                // wrapper structure. Verify the additional actual owner write.
                owner.rescueTick(++tick);
                expect(c,"data modify storage fixture:dst list append value 'x'","commands.data.storage.modified");
                var fields=new LinkedHashMap<>(expected.children());
                var wrapped=new ArrayList<Tag>();
                for(Tag item:((ListTag)fields.get("list")).elements())wrapped.add(new CompoundTag(Map.of("",item)));
                wrapped.add(new CompoundTag(Map.of("",new StringTag("x"))));
                fields.put("list",new ListTag(10,wrapped));expected=new CompoundTag(fields);
                exact(data(c,"fixture:dst"),expected,"mixed appended owner");
                exact((CompoundTag)contents(path).children().get("dst"),expected,"mixed appended saved");
                var mixedJournal=journal(logs).batches();
                if(mixedJournal.size()!=++batches||mixedJournal.getLast().tick()!=tick||
                        !Arrays.equals(mixedJournal.getLast().records().getFirst().payload(),Files.readAllBytes(path)))
                    throw new AssertionError("mixed list durable record");
                expect(c,"data get storage fixture:dst list[-1]","commands.data.storage.query");
                byte[] before=Files.readAllBytes(path);
                expect(c,"data modify storage fixture:dst list[-1] set value 'x'","commands.data.merge.failed");
                if(!Arrays.equals(before,Files.readAllBytes(path)))throw new AssertionError("mixed list no-op saved");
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
            System.out.println("34 native storage commands plus mixed append, "+batches+" exact durable namespace batches, reads/guards and cold replay passed");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
