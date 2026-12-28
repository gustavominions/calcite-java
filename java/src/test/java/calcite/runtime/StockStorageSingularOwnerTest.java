package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import static calcite.runtime.StockCommandFeedback.*;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Physical stock owner, singular failures/read/cold and actual direct numeric allocation. */
public final class StockStorageSingularOwnerTest {
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static CompoundTag seed(){
        int[] values=new int[65_536];for(int i=0;i<values.length;i++)values[i]=i;
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("bulk",new IntArrayTag(values));fields.put("single",new IntArrayTag(new int[]{-7}));fields.put("empty",new ByteArrayTag(new byte[0]));
        fields.put("rows",StockStoragePathTest.tag("[{k:1,v:{n:7}},{k:2,v:{n:9}},{k:1,v:{n:8}}]"));
        fields.put("sources",StockStoragePathTest.tag("[1,2,3]"));fields.put("target",new ListTag(0,List.of()));
        return new CompoundTag(fields);
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag compound){var ordered=new TreeMap<String,Tag>();
            for(var row:compound.children().entrySet())ordered.put(row.getKey(),canonical(row.getValue()));return new CompoundTag(ordered);}
        if(tag instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(StockStorageSingularOwnerTest::canonical).toList());
        return tag;
    }
    // Keep the full-path reference in the same JVM: Map.of's error-wrapper
    // compound field order is randomized between JVMs even before this port.
    private static List<byte[]> fullReference(Tag data,String path)throws Exception{
        try{
            var found=StockStoragePath.findRequired(data,path);
            if(found.size()!=1)return reply(true,true,"commands.data.get.multiple").orElseThrow();
            return reply(true,false,"commands.data.storage.query",text("fixture:one"),
                    new TranslatableText.Text(StockNbtPretty.render(found.getFirst()))).orElseThrow();
        }catch(StockStoragePath.Failure missing){return reply(true,true,missing.key,text(missing.path)).orElseThrow();}
    }
    private static void feedback(StockDataCommands storage,String command,String key,List<byte[]> expected,MessageDigest digest)throws Exception{
        var packets=storage.execute(command,4,true).orElseThrow(()->new AssertionError("not executed "+command));
        check(packets.size()==expected.size(),"full-reference packet count");
        for(int i=0;i<packets.size();i++)check(Arrays.equals(packets.get(i),expected.get(i)),"raw packet differs from full reference: "+command);
        var message=PlayChatPresentation.decodeSystem(packets.getFirst());var component=(CompoundTag)message.content();
        if(component.children().get("extra") instanceof ListTag extra)component=(CompoundTag)extra.elements().getFirst();
        eq(component.children().get("translate"),new StringTag(key));
        // Cross-process evidence uses sorted compound key order only; the
        // raw same-process equality above remains mandatory for every packet.
        digest.update(new PlayChatPresentation.SystemMessage(canonical(message.content()),message.overlay()).encode());
    }
    private static final List<String> READS=List.of("bulk[]","bulk[12345]","bulk[-1]","bulk[].missing","single[]","empty[]",
            "rows[{k:1}].v","rows[{k:2}].v","rows[{k:99}].v","rows[].v.n","rows[].absent");
    private static final List<String> KEYS=List.of("commands.data.get.multiple","commands.data.storage.query","commands.data.storage.query",
            "arguments.nbtpath.nothing_found","commands.data.storage.query","arguments.nbtpath.nothing_found","commands.data.get.multiple",
            "commands.data.storage.query","arguments.nbtpath.nothing_found","commands.data.get.multiple","arguments.nbtpath.nothing_found");
    private static void readAll(StockDataCommands commands,SavedWorldStart.CommandStorageReader reader,MessageDigest digest)throws Exception{
        var current=reader.read("fixture","one");
        for(int i=0;i<READS.size();i++)feedback(commands,"data get storage fixture:one "+READS.get(i),KEYS.get(i),fullReference(current,READS.get(i)),digest);
        eq(commands.functionArguments("storage fixture:one","rows[{k:2}].v",null,List.of()).orElseThrow(),new CompoundTag(Map.of("n",new IntTag(9))));
        check(commands.functionArguments("storage fixture:one","rows[{k:1}].v",null,List.of()).isEmpty(),"multi macro argument");
        check(commands.functionArguments("storage fixture:one","rows[{k:99}].v",null,List.of()).isEmpty(),"missing macro argument");
        eq(StockDataCommands.storageNumber(reader,StockDataCommands.storageQuery("fixture:one","bulk[]")),OptionalInt.empty());
        eq(StockDataCommands.storageNumber(reader,StockDataCommands.storageQuery("fixture:one","single[]")),OptionalInt.of(-7));
        eq(StockDataCommands.storageNumber(reader,StockDataCommands.storageQuery("fixture:one","rows[{k:2}].v.n")),OptionalInt.of(9));
        eq(StockDataCommands.storageNumber(reader,StockDataCommands.storageQuery("fixture:one","rows[{k:1}].v.n")),OptionalInt.empty());
    }
    private static void entityReads(StockDataCommands commands)throws Exception{
        var pos=new calcite.game.Vec3(1,64,2);var zero=new calcite.game.Vec3(0,0,0);
        var body=new calcite.game.AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new calcite.game.AuthoritativeMovement.Snapshot(body,new calcite.game.AuthoritativeMovement.Angles(0,0),
                calcite.game.AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        var player=new PreparedCohortService.Player(new UUID(0,1),"Alice",1,"minecraft:overworld",motion,7);
        var players=List.of(player);
        var one=commands.execute("data get entity Alice XpLevel",4,true,player,players).orElseThrow();
        var reference=reply(true,false,"commands.data.entity.query",text("Alice"),
                new TranslatableText.Text(StockNbtPretty.render(new IntTag(7)))).orElseThrow();
        check(Arrays.equals(one.getFirst(),reference.getFirst()),"existing player singular field raw packet");
        var multi=commands.execute("data get entity Alice Pos[]",4,true,player,players).orElseThrow();
        check(Arrays.equals(multi.getFirst(),reply(true,true,"commands.data.get.multiple").orElseThrow().getFirst()),"existing player multiple field raw packet");
        check(commands.execute("data get entity Alice XpLevel",1,true,player,players).isEmpty(),"entity read permission unchanged");
        var args=commands.functionArguments("entity Alice",null,player,players).orElseThrow();
        eq(args.children().get("XpLevel"),new IntTag(7));
        check(commands.functionArguments("entity Alice","Pos[]",player,players).isEmpty(),"player macro multi refused");
    }
    private static volatile int sink;
    private static void bench(SavedWorldStart.CommandStorageReader reader)throws Exception{
        var query=StockDataCommands.storageQuery("fixture:one","bulk[]");
        for(int i=0;i<40;i++)eq(StockDataCommands.storageNumber(reader,query),OptionalInt.empty());
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId(),bytes=mx.getThreadAllocatedBytes(thread),start=System.nanoTime();int sum=0;
        for(int i=0;i<100;i++){var v=StockDataCommands.storageNumber(reader,query);eq(v,OptionalInt.empty());sum+=v.orElse(-1);}
        long wall=System.nanoTime()-start;bytes=mx.getThreadAllocatedBytes(thread)-bytes;sink=sum;
        System.out.printf(Locale.ROOT,"actual numeric wildcard 65536 cells x100 allocation=%d elapsed-ms=%.3f checksum=%d%n",bytes,wall/1e6,sink);
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("storage-singular-owner");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(root);
            var rescue=Files.createDirectory(scratch.resolve("rescue"));
            try(var init=SavedWorldStart.open(root)){init.stockCommandStorage(root).write("fixture","one",seed());}
            var file=root.resolve("data/fixture/command_storage.dat");var journal=rescue.resolve("journal-1.bin");
            byte[] original=Files.readAllBytes(file),after;var digest=MessageDigest.getInstance("SHA-256");
            try(var owner=SavedWorldStart.openWithRescueJournal(root,rescue,"world",16L<<20)){
                var commands=new StockDataCommands(root);commands.bind(owner);var reader=owner.commandStorageReader();
                if(args.length==1&&args[0].equals("--bench")){bench(reader);return;}
                byte[] beforeJournal=Files.exists(journal)?Files.readAllBytes(journal):null;
                readAll(commands,reader,digest);entityReads(commands);
                check(Arrays.equals(original,Files.readAllBytes(file)),"read created storage write");
                check(Arrays.equals(beforeJournal,Files.exists(journal)?Files.readAllBytes(journal):null),"read created journal write");
                owner.rescueTick(71);
                feedback(commands,"data modify storage fixture:one target append from storage fixture:one sources[]","commands.data.storage.modified",
                        reply(true,false,"commands.data.storage.modified",text("fixture:one")).orElseThrow(),digest);
                eq(reader.read("fixture","one").children().get("target"),StockStoragePathTest.tag("[1,2,3]"));
                after=Files.readAllBytes(file);check(!Arrays.equals(original,after),"all-source edit did not commit");
                check(Files.exists(journal)&&!Arrays.equals(beforeJournal,Files.readAllBytes(journal)),"actual mutation journal absent");
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(root,rescue,"world",16L<<20)){
                var commands=new StockDataCommands(root);commands.bind(cold);var reader=cold.commandStorageReader();
                check(Arrays.equals(after,Files.readAllBytes(file)),"cold physical image changed");
                eq(reader.read("fixture","one").children().get("target"),StockStoragePathTest.tag("[1,2,3]"));
                readAll(commands,reader,digest);entityReads(commands);
            }
            System.out.println("23 raw packets exact to same-JVM full reference, 8 scalar lens results, 6 macro reads, one durable all-source edit, 4 existing player read packets and macro permission controls, cold image; normalized packet SHA-256 "+HexFormat.of().formatHex(digest.digest())+", raw file SHA-256 "+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(after)));
        }finally{try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
