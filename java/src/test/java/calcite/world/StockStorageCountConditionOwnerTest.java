package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService.Player;
import calcite.runtime.StockDataCommands;
import calcite.runtime.StockExecuteCommand;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;

import java.nio.file.*;
import java.util.*;

public final class StockStorageCountConditionOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Player peer(int n){
        var pos=new Vec3(n,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new Player(new UUID(0,n),"Peer"+n,n,"minecraft:overworld",motion,0,-1,0,-1,20)
                .withSelectorOrder(n,n);
    }
    private static final Player A=peer(1),B=peer(2);
    private static final List<Player> PEERS=List.of(B,A);
    private static CompoundTag feedback(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return tag;
    }
    private static void check(byte[] packet,String key,Integer count)throws Exception{
        var tag=feedback(packet);
        eq(tag.children().get("translate"),new StringTag(key));
        if(count!=null)eq(((ListTag)tag.children().get("with")).elements(),List.of(new IntTag(count)));
    }
    private static Optional<List<byte[]>> execute(StockDataCommands storage,String command,int permission,
            boolean replies,Player source,List<String> trace)throws Exception{
        return StockExecuteCommand.execute(command,permission,replies,source,PEERS,null,null,storage,
                (nested,who,players)->{
                    trace.add((who==null?"console":who.name())+" "+nested);
                    return storage.execute(nested,permission,replies,who,players);
                });
    }
    private static final String PASS_COUNT="commands.execute.conditional.pass_count",
            FAIL_COUNT="commands.execute.conditional.fail_count",
            PASS="commands.execute.conditional.pass",FAIL="commands.execute.conditional.fail";
    private record Row(String path,int count){}
    private static final List<Row> ROWS=List.of(
            new Row("rows[]",4),
            new Row("rows[{id:\"a\"}]",3),
            new Row("rows[{id:\"a\"}].vals[]",5),
            new Row("rows[-1].vals[-1]",1),
            new Row("rows[4]",0),
            new Row("rows[-5]",0),
            new Row("rows[].vals[]",6),
            new Row("rows[].vals[].unused",0),
            new Row("rows{bad:1}",0),
            new Row("{mode:\"fixture\"}.rows[]",4),
            new Row("{mode:\"other\"}.rows[]",0),
            new Row("mixed[]",4),
            new Row("mixed[{k:9}].k",1),
            new Row("mixed[3].missing",0),
            new Row("mixed[2][]",2),
            new Row("mixed[{nested:{a:1}}]",1),
            new Row("\"with space\".data",1),
            new Row("bytes[]",32768),
            new Row("ints[]",32768),
            new Row("longs[]",32768),
            new Row("ints[-32768]",1),
            new Row("ints[-32769]",0),
            new Row("longs[].no",0),
            new Row("bytes[{x:1}]",0),
            new Row("missing[]",0)
    );
    private static void readRows(StockDataCommands storage,Player source,List<String> trace)throws Exception{
        for(Row row:ROWS){
            String args=" data storage fixture:one "+row.path;
            var yes=execute(storage,"execute if"+args,4,true,source,trace).orElseThrow(()->new AssertionError("refused if "+row+" source="+source));
            eq(yes.size(),1);check(yes.getFirst(),row.count>0?PASS_COUNT:FAIL,row.count>0?row.count:null);
            var no=execute(storage,"execute unless"+args,4,true,source,trace).orElseThrow(()->new AssertionError("refused unless "+row));
            eq(no.size(),1);check(no.getFirst(),row.count>0?FAIL_COUNT:PASS,row.count>0?row.count:null);
        }
    }
    private static CompoundTag physical(Path file)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        return (CompoundTag)((CompoundTag)data.children().get("contents")).children().get("one");
    }
    private static int batches(Path journal)throws Exception{
        if(!Files.exists(journal))return 0;
        var frames=RescueJournalFrames.read(Files.readAllBytes(journal));
        eq(frames.problem(),null);eq(frames.torn(),0);
        return frames.batches().size();
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("storage-count-condition");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(world);
            var rescue=Files.createDirectory(scratch.resolve("rescue"));Path file=world.resolve(KEY),journal=rescue.resolve("journal-1.bin");
            var body=(CompoundTag)StockStoragePathTest.tag("{mode:\"fixture\",rows:[{id:\"a\",vals:[1,2]},{id:\"b\",vals:[3]},{id:\"a\",vals:[]},{id:\"a\",vals:[4,5,6]}],mixed:[7,{k:9},[\"x\",2],{nested:{a:1}}],\"with space\":{data:1}}");
            var source=new LinkedHashMap<>(body.children());
            source.put("bytes",new ByteArrayTag(new byte[32768]));
            source.put("ints",new IntArrayTag(new int[32768]));
            source.put("longs",new LongArrayTag(new long[32768]));
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),
                    new CompoundTag(Map.of("contents",new CompoundTag(Map.of("one",new CompoundTag(source))))),ignored->{});
            byte[] before=Files.readAllBytes(file);var trace=new ArrayList<String>();
            try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var storage=new StockDataCommands(world);storage.bind(owner);
                readRows(storage,A,trace);readRows(storage,null,trace);
                eq(trace,List.of());eq(batches(journal),0);eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                // Empty storage reads neither create a target file nor journal record.
                var missing=execute(storage,"execute unless data storage absent:one missing",4,true,A,trace).orElseThrow();
                check(missing.getFirst(),PASS,null);
                eq(Files.exists(world.resolve("data/absent/command_storage.dat")),false);
                var quiet=execute(storage,"execute if data storage fixture:one rows[]",4,false,A,trace).orElseThrow();
                eq(quiet,List.of());
                // Native forked terminal errors are suppressed, positive feedback remains per source.
                var fork=execute(storage,"execute as @a if data storage fixture:one rows[]",4,true,A,trace).orElseThrow();
                eq(fork.size(),2);for(byte[] packet:fork)check(packet,PASS_COUNT,4);
                eq(execute(storage,"execute as @a unless data storage fixture:one rows[]",4,true,A,trace).orElseThrow(),List.of());
                // All read refusals preserve the existing dispatch authority.
                for(String refused:List.of("execute if data entity @s Pos[]","execute if data block 0 64 0 Foo",
                        "execute if data storage bad::id rows[]","execute if data storage fixture:one rows[",
                        "execute if data storage fixture:one rows[] run"))
                    eq(execute(storage,refused,4,true,A,trace).isPresent(),false);
                eq(execute(storage,"execute if data storage fixture:one rows[]",1,true,A,trace).isPresent(),false);
                eq(execute(null,"execute if data storage fixture:one rows[]",4,true,A,trace).isPresent(),false);
                // A false run branch never invokes its dispatcher.
                eq(execute(storage,"execute if data storage fixture:one missing run data modify storage fixture:one wrote set value 99",
                        4,true,A,trace).orElseThrow(),List.of());
                eq(trace,List.of());eq(batches(journal),0);eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                owner.rescueTick(1);
                var yes=execute(storage,"execute if data storage fixture:one rows[] unless data storage fixture:one missing run data modify storage fixture:one wrote set value 1",
                        4,true,A,trace).orElseThrow();
                eq(yes.size(),1);eq(trace,List.of("Peer1 data modify storage fixture:one wrote set value 1"));
                eq(physical(file).children().get("wrote"),new IntTag(1));eq(batches(journal),1);
                // A positionless function source runs the same authorized
                // storage-only condition and dispatches without a fictitious player.
                owner.rescueTick(2);
                var console=execute(storage,"execute if data storage fixture:one wrote run execute unless data storage fixture:one absent run data modify storage fixture:one wrote set value 2",
                        4,true,null,new ArrayList<>()).orElseThrow();
                // In the production dispatcher nested execute goes through
                // StockExecuteCommand itself (the plan already contains nested).
                eq(console.size(),1);eq(physical(file).children().get("wrote"),new IntTag(2));eq(batches(journal),2);
                var after=RescueJournalFrames.read(Files.readAllBytes(journal));
                eq(Arrays.equals(after.batches().getLast().records().getFirst().payload(),Files.readAllBytes(file)),true);
            }
            try(var reopened=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var storage=new StockDataCommands(world);storage.bind(reopened);
                readRows(storage,A,new ArrayList<>());
                eq(physical(file).children().get("wrote"),new IntTag(2));
                eq(physical(file).children().get("longs"),source.get("longs"));
            }
            System.out.println(ROWS.size()*6+" source count/feedback checks across player, positionless and cold owner; 98304 primitive elements; 2 exact durable conditional writes");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
