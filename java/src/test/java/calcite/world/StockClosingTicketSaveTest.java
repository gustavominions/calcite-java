package calcite.world;

import calcite.game.ChunkTickets;
import calcite.runtime.StockClosingTicketsGraphFixture;
import calcite.wire.NbtCodec;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual existing canonical stock forced/portal records, graph
 * snapshot of the native terminal table, physical cold source. */
public final class StockClosingTicketSaveTest {
    private static final String DIM="minecraft:overworld",KEY="dimensions/minecraft/overworld/data/minecraft/chunk_tickets.dat";
    private record Fixture(Path world,Path logs){Path file(){return world.resolve(KEY);}}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static CompoundTag row(String type,int x,int z,long ticks){
        var fields=new HashMap<String,Tag>();fields.put("type",new StringTag("minecraft:"+type));
        fields.put("level",new IntTag(type.equals("forced")?31:30));
        if(ticks!=0)fields.put("ticks_left",new LongTag(ticks));
        fields.put("chunk_pos",new IntArrayTag(new int[]{x,z}));
        return new CompoundTag(fields);
    }
    public static CompoundTag initial(){
        var rows=List.<Tag>of(row("forced",8,-3,0),row("portal",-2,1,300),
                row("portal",0,0,7),row("forced",2,3,0),row("portal",23,-20,1),
                row("forced",0,0,0),row("portal",-5,-8,0),row("forced",-7,-2,0),row("forced",2,-3,0));
        return new CompoundTag(Map.of("tickets",new ListTag(10,rows)));
    }
    private static Fixture setup(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        var f=new Fixture(world,logs);Files.createDirectories(f.file().getParent());
        write(f,initial());return f;
    }
    private static void write(Fixture f,CompoundTag data)throws IOException{
        var root=new HashMap<String,Tag>();root.put("data",data);root.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        Files.write(f.file(),AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(root)))));
    }
    private static SavedWorldStart open(Fixture f)throws IOException{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        save.enableTicketedBootstrap();return save;
    }
    private static StockClosingTicketsGraphFixture.Cut capture(SavedWorldStart save,Fixture f,boolean age)throws IOException{
        return StockClosingTicketsGraphFixture.close(save,f.world,DIM,age);
    }
    private static List<RescueJournalFrames.Batch> batches(Fixture f)throws IOException{
        Path path=f.logs.resolve("journal-1.bin");
        if(!Files.exists(path))return List.of();
        var parsed=RescueJournalFrames.read(Files.readAllBytes(path));
        check(parsed.problem()==null&&parsed.torn()==0,"invalid closing ticket journal");
        return parsed.batches();
    }
    private static byte[] journal(Fixture f,long tick)throws IOException{
        var batch=batches(f).getLast();check(batch.tick()==tick&&batch.records().size()==1,"wrong closing ticket source frame");
        var row=batch.records().getFirst();check(row.key().equals(KEY)&&row.tick()==tick,"wrong closing ticket journal key");
        return row.payload();
    }
    private static CompoundTag read(Fixture f)throws IOException{return StockClosingTicketData.canonical(WorldTimeFiles.Image.capture(f.file()));}
    private static void witness(Fixture f,Path out,String phase)throws IOException{
        if(out!=null){Files.createDirectories(out);Files.copy(f.file(),out.resolve(phase+".dat"),StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void checkKnown(StockClosingTicketsGraphFixture.Cut cut)throws IOException{
        var prior=StockClosingTicketData.rows(initial());var next=StockClosingTicketData.rows(cut.snapshot().packed());
        check(prior.forced().equals(next.forced())&&prior.portals().keySet().equals(next.portals().keySet())
                &&next.portals().equals(cut.timers()),"detached native snapshot changed anchor authority");
        check(cut.timers().equals(Map.of(new ChunkPos(0,0).pack(),6L,new ChunkPos(-2,1).pack(),300L,
                new ChunkPos(23,-20).pack(),1L,new ChunkPos(-5,-8).pack(),0L)),"actual current ticket counters differ "+cut.timers());
    }
    private static void positive(Fixture f,Path out)throws Exception{
        var original=Files.readAllBytes(f.file());witness(f,out,"before");
        try(var save=open(f)){
            var cut=capture(save,f,true);checkKnown(cut);
            check(Arrays.equals(original,Files.readAllBytes(f.file())),"detached close snapshot wrote before terminal cut");
            check(!cut.snapshot().packed().equals(initial()),"fixture did not change native terminal order");
            save.rescueTick(20);cut.writer().checkpointClosing(cut.timers(),cut.snapshot());
            check(read(f).equals(cut.snapshot().packed())&&Arrays.equals(journal(f,20),Files.readAllBytes(f.file())),"actual terminal descriptor not detached native order");
            witness(f,out,"closing");check(save.checkpointDrainedRescue(),"exact terminal ticket source did not retire");
        }
        try(var cold=open(f)){
            var cut=capture(cold,f,false);checkKnown(cut);
            // The native cold graph reactivates the same existing anchors.
            // Its ordinary next stop is also exactly the detached pack.
            cold.rescueTick(40);cut.writer().checkpointClosing(cut.timers(),cut.snapshot());
            check(read(f).equals(cut.snapshot().packed()),"cold terminal descriptor differs");
            witness(f,out,"cold");
        }
    }
    private static void child(Fixture f)throws Exception{
        try(var save=open(f)){
            var cut=capture(save,f,true);checkKnown(cut);
            cut.writer().observeClosingStage(stages->{
                var stage=stages.getFirst();
                check(stage.target().equals(f.file())&&Arrays.equals(journal(f,20),Files.readAllBytes(stage.temporary())),"halt not after durable exact ticket source");
                Runtime.getRuntime().halt(90);
            });
            save.rescueTick(20);cut.writer().checkpointClosing(cut.timers(),cut.snapshot());
        }
    }
    private static void interrupted(Fixture f,boolean replace)throws Exception{
        var prior=Files.readAllBytes(f.file());
        if(replace){
            Path[] foreign={null};var save=open(f);
            try{
                var cut=capture(save,f,true);checkKnown(cut);
                cut.writer().observeClosingStage(stages->{
                    foreign[0]=stages.getFirst().temporary();var substitute=Files.createTempFile(foreign[0].getParent(),"ticket-foreign-", ".tmp");
                    Files.write(substitute,Files.readAllBytes(foreign[0]));
                    Files.move(substitute,foreign[0],StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                });
                save.rescueTick(20);
                try{cut.writer().checkpointClosing(cut.timers(),cut.snapshot());throw new AssertionError("foreign closing ticket stage accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.CHUNK_TICKETS,"wrong closing ticket fence");}
                try{save.checkpointDrainedRescue();throw new AssertionError("foreign ticket stage retired exact source");}catch(IOException expected){}
            }finally{try{save.close();throw new AssertionError("ambiguous closing ticket cut closed healthy");}catch(IOException expected){}}
            check(Arrays.equals(journal(f,20),Files.readAllBytes(foreign[0])),"foreign closing ticket stage changed");
        }else{
            String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var p=new ProcessBuilder(java,"-ea","-Xmx450m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                    StockClosingTicketSaveTest.class.getName(),f.world.toString(),f.logs.toString()).inheritIO().start();
            check(p.waitFor(60,TimeUnit.SECONDS)&&p.exitValue()==90,"actual terminal ticket cut interruption missing");
        }
        check(Arrays.equals(prior,Files.readAllBytes(f.file())),"old terminal ticket file changed");
        var intended=journal(f,20);
        try(var cold=open(f)){
            var cut=capture(cold,f,false);checkKnown(cut);
            check(Arrays.equals(intended,Files.readAllBytes(f.file())),"exact native terminal ticket replay differs");
        }
    }
    private static void fallback(Fixture f)throws Exception{
        // Existing permissive logical source retains this unrelated
        // field. The new order-only scope must not normalize it.
        var fields=new LinkedHashMap<>(initial().children());fields.put("fixture:old",new IntTag(7));
        var input=new CompoundTag(fields);write(f,input);var before=Files.readAllBytes(f.file());
        try(var save=open(f)){
            var cut=capture(save,f,false);
            cut.writer().checkpointClosing(cut.timers(),cut.snapshot());
            check(Arrays.equals(before,Files.readAllBytes(f.file()))&&batches(f).isEmpty(),"unknown source was normalized");
        }
        // Detached projection refuses even recognized nonpersistent
        // runtime ticket kinds. Existing graph/admission is unaffected.
        var actual=new ChunkTickets((sim,k,l,decreased)->{});
        actual.add(8,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31));
        actual.add(9,new ChunkTickets.Ticket(ChunkTickets.Type.UNKNOWN,33));
        var prior=actual.pack();
        check(actual.ordinaryClosingPersistentSnapshot().isEmpty()&&actual.pack().equals(prior),"unknown runtime/shadow scope acquired terminal projection");
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2){child(new Fixture(Path.of(args[0]),Path.of(args[1])));return;}
        var temp=Files.createTempDirectory("ordinary-closing-tickets");
        try{
            var f=setup(temp.resolve("positive"));Path out=args.length==1?Files.createDirectories(Path.of(args[0])):null;
            if(WorldTimeFiles.OrdinaryClosingTicketSource.capture(f.world,DIM)==null){
                System.out.println("strict physical closing ticket identity unavailable");return;
            }
            positive(f,out);fallback(setup(temp.resolve("fallback")));
            interrupted(setup(temp.resolve("halt")),false);interrupted(setup(temp.resolve("replace")),true);
            System.out.println("ordinary canonical closing tickets: real forced/portal graph, detached exact native terminal order, current countdown, cold source, unknown and shadow fallback, actual halt and foreign same-byte stage");
        }finally{try(var walk=Files.walk(temp)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
