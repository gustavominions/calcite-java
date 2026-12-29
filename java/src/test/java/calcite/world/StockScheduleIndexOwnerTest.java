package calcite.world;

import calcite.pack.ServerFunctions;
import calcite.runtime.StockDataCommands;
import calcite.runtime.StockFunctionCommands;
import calcite.wire.NbtCodec.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native queue order, especially the intentionally stale overdue name table, and physical owner. */
public final class StockScheduleIndexOwnerTest {
    private static final String SCHEDULE="data/minecraft/scheduled_events.dat",STORAGE="data/fixture/command_storage.dat";
    private static void eq(Object want,Object got){if(!Objects.equals(want,got))throw new AssertionError(want+" != "+got);}
    private static SavedScheduledFunctions.Callback callback(String id){return new SavedScheduledFunctions.Callback(
            id.startsWith("#")?SavedScheduledFunctions.Kind.FUNCTION_TAG:SavedScheduledFunctions.Kind.FUNCTION,
            id.startsWith("#")?id.substring(1):id);}
    private static String spelled(SavedScheduledFunctions.Callback c){return (c.kind()==SavedScheduledFunctions.Kind.FUNCTION_TAG?"#":"")+c.id();}
    private static SavedScheduledFunctions fresh(){return SavedScheduledFunctions.load(Optional.empty());}
    private static void nativeTrace()throws Exception{
        var q=fresh();int rows=0,packed=0,delivered=0;
        try(var in=Objects.requireNonNull(StockScheduleIndexOwnerTest.class.getResourceAsStream("stock-schedule-index-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t",-1);rows++;
                switch(f[0]){
                    case "s" -> q.schedule(f[1],Long.parseLong(f[2]),callback(f[3]));
                    case "r" -> eq(Integer.parseInt(f[2]),q.remove(f[1]));
                    case "c" -> q.pack();
                    case "p" -> {
                        eq(f[1],String.join(",",new TreeSet<>(q.ids())));
                        eq(ChunkSidecarNbt.snbt(f[2]),q.packed());
                        packed++;
                    }
                    case "d" -> {
                        long now=Long.parseLong(f[1]);int mode=Integer.parseInt(f[2]);int[] removed={-1};
                        var got=new ArrayList<String>();
                        q.runDue(now,ref->{
                            var id=spelled(ref);got.add(id);
                            if(id.equals("fixture:first")&&mode!=0){
                                q.schedule("fixture:tie",now,callback("fixture:third"));
                                if(mode==2)removed[0]=q.remove("fixture:tie");
                            }
                        });
                        eq(f[3],String.join(",",got));eq(Integer.parseInt(f[4]),removed[0]);delivered+=got.size();
                    }
                    default -> throw new AssertionError(line);
                }
                eq(Boolean.parseBoolean(f[f.length-1]),q.dirty());
            }
        }
        eq(0,q.packed().children().get("events") instanceof ListTag l?l.elements().size():-1);
        if(rows<400||packed<15||delivered<50)throw new AssertionError("incomplete native witness");
        System.out.println("native queue rows="+rows+" packed checkpoints="+packed+" delivered references="+delivered);
    }
    private static void put(Path root,String name,String content)throws Exception{
        var p=root.resolve(name);Files.createDirectories(p.getParent());Files.writeString(p,content);
    }
    private static void command(StockFunctionCommands commands,ServerFunctions catalog,SavedScheduledFunctions q,String tail)throws Exception{
        var result=commands.schedule("schedule "+tail,2,false,Optional.of(catalog),Optional.of(q),100);
        if(result.isEmpty())throw new AssertionError(tail);
    }
    private static String sha(byte[] p)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(p));}
    private static void physical()throws Exception{
        var root=Files.createTempDirectory("stock-schedule-index");
        try{
            var world=Files.createDirectory(root.resolve("world"));var rescue=Files.createDirectory(root.resolve("rescue"));
            SavedWorldStartTest.setUp(world);
            var pack=world.resolve("datapacks/fixture");
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"fixture\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            for(int i=0;i<96;i++)put(pack,"data/fixture/function/q"+i+".mcfunction","data modify storage fixture:result due append value "+i+"\n");
            put(pack,"data/fixture/tags/function/group.json","{\"values\":[\"fixture:q4\",\"fixture:q2\"]}");
            var commands=new StockFunctionCommands();byte[] first,finalBytes,storageBytes;
            CompoundTag firstPacked,finalPacked;
            try(var save=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
                var schedule=save.prepareStockFunctionSchedule();var q=schedule.events();var catalog=ServerFunctions.load(save.dataPacks());
                for(int i=0;i<96;i++)command(commands,catalog,q,"function fixture:q"+i+" "+(200+i%17)+"t append");
                for(int i=0;i<96;i+=3)command(commands,catalog,q,"clear fixture:q"+i);
                for(int i=1;i<96;i+=3)command(commands,catalog,q,"function fixture:q"+i+" "+(400+i%11)+"t replace");
                command(commands,catalog,q,"function fixture:q7 5t append");
                command(commands,catalog,q,"function #fixture:group 5t append");
                command(commands,catalog,q,"function fixture:q4 5t append");
                command(commands,catalog,q,"function fixture:q7 5t append");
                firstPacked=q.packed();eq(67,((ListTag)firstPacked.children().get("events")).elements().size());
                eq(Optional.empty(),commands.schedule("schedule clear fixture:q7",1,false,Optional.of(catalog),Optional.of(q),100));
                eq(firstPacked,q.packed());
                save.rescueTick(1);schedule.checkpoint();first=Files.readAllBytes(world.resolve(SCHEDULE));
                // Live callback references are consumed through the actual existing scheduled function owner.
                var due=new ArrayList<SavedScheduledFunctions.Callback>();q.runDue(105,due::add);
                eq(List.of("fixture:q7","#fixture:group","fixture:q4"),due.stream().map(StockScheduleIndexOwnerTest::spelled).toList());
                var data=new StockDataCommands(world);data.bind(save);
                save.rescueTick(2);data.execute("data merge storage fixture:result {due:[]}",2,false).orElseThrow();
                for(var ref:due)commands.scheduled(ref,catalog,(line,level)->data.execute(line,level,false));
                eq(new ListTag(3,List.of(new IntTag(7),new IntTag(4),new IntTag(2),new IntTag(4))),
                        save.stockCommandStorage(world).read("fixture","result").children().get("due"));
                finalPacked=q.packed();eq(64,((ListTag)finalPacked.children().get("events")).elements().size());
                save.rescueTick(3);schedule.checkpoint();finalBytes=Files.readAllBytes(world.resolve(SCHEDULE));
                storageBytes=Files.readAllBytes(world.resolve(STORAGE));
            }
            var read=RescueJournalFrames.read(Files.readAllBytes(rescue.resolve("journal-1.bin")));
            eq(null,read.problem());eq(0L,(long)read.torn());
            var images=read.batches().stream().flatMap(b->b.records().stream()).filter(r->r.key().equals(SCHEDULE)).toList();
            eq(2,images.size());if(!Arrays.equals(first,images.getFirst().payload())||!Arrays.equals(finalBytes,images.getLast().payload()))
                throw new AssertionError("physical schedule journal differs");
            try(var cold=SavedWorldStart.open(world)){
                var schedule=cold.prepareStockFunctionSchedule();
                eq(finalPacked,schedule.events().packed());
                eq(64,schedule.events().ids().size());
                if(!Arrays.equals(finalBytes,Files.readAllBytes(world.resolve(SCHEDULE)))||!Arrays.equals(storageBytes,Files.readAllBytes(world.resolve(STORAGE))))
                    throw new AssertionError("cold read mutated physical owner");
            }
            System.out.println("physical schedule first="+sha(first)+" final="+sha(finalBytes)+" storage="+sha(storageBytes)+"; 67/64 queued, 4 ordered actual stock function effects, 2 exact schedule journal images, cold reopen");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{nativeTrace();physical();}
}
