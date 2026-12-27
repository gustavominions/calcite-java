package calcite.runtime;

import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Existing physical stock storage owner plus its actual portal timer graph. */
public final class StockTimedTicketFixture {
    public static final List<String> DIMS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final ChunkPos CENTER=new ChunkPos(0,0),SECOND=new ChunkPos(2,3),
            THIRD=new ChunkPos(-2,1),FORCED=new ChunkPos(20,-20);
    private StockTimedTicketFixture(){}
    public static String key(String dim){return "dimensions/"+dim.replace(':','/')+"/data/minecraft/chunk_tickets.dat";}
    public static CompoundTag row(String type,int level,ChunkPos pos,Long ticks){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("type",new StringTag(type));fields.put("level",new IntTag(level));
        fields.put("chunk_pos",new IntArrayTag(new int[]{pos.x(),pos.z()}));
        if(ticks!=null)fields.put("ticks_left",new LongTag(ticks));
        return new CompoundTag(fields);
    }
    private static CompoundTag data(Tag... rows){
        return rows.length==0?new CompoundTag(Map.of()):new CompoundTag(Map.of("tickets",new ListTag(10,List.of(rows))));
    }
    private static CompoundTag forced(){return row("minecraft:forced",31,FORCED,null);}
    public static CompoundTag initial(){return data(row("minecraft:portal",30,CENTER,1L),forced());}
    public static CompoundTag first(){return data(row("minecraft:portal",30,CENTER,null),forced(),row("minecraft:portal",30,SECOND,300L));}
    public static CompoundTag last(){return data(forced(),row("minecraft:portal",30,SECOND,300L),row("minecraft:portal",30,THIRD,300L));}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static TicketedStockChunks.Storage open(Path root,SavedWorldStart owner,String dim)throws IOException{
        return owner.openStockChunkStorage(dim,StockLocalBlockCommandOwnerTest.settings(root),
                SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static TicketedStockLevel level(Path root,SavedWorldStart owner,String dim)throws IOException{
        var bounds=owner.realms().stream().filter(r->r.name().equals(dim)).findFirst().orElseThrow().bounds();
        return new TicketedStockLevel(4,1,open(root,owner,dim),at->{throw new AssertionError("ticket fixture must not generate");},
                new Immediate(),bounds.hasSky(),SavedChunkTicks.stockOwner(),()->0L,bounds);
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,java.util.concurrent.TimeUnit unit){return false;}
    }
    public static void seedEnd(Path root)throws IOException{StockEndMapRasterOwnerTest.seedEnd(root);}
    public static void warm(Path root)throws Exception{
        // Finish any ordinary cold block/light hydration before the
        // timed ticket-only journaling cut, without a saver journal.
        try(var owner=SavedWorldStart.open(root)){
            for(String dim:DIMS)try(var level=level(root,owner,dim)){
                level.restoreTickets(TicketSavedData.stockTickets(owner.stockChunkTickets(dim)).tickets());
                TicketedStockReadinessTest.install(level,CENTER);
            }
        }
    }
    public static CompoundTag emptyInitial(){return data(row("minecraft:portal",30,CENTER,1L));}
    public static CompoundTag emptyFirst(){return data(row("minecraft:portal",30,CENTER,null));}
    public record EmptyCut(byte[] first,byte[] last){}
    public static EmptyCut empty(Path root,Path logs)throws Exception{
        String dim=DIMS.getFirst();var path=root.resolve(key(dim));
        try(var owner=SavedWorldStart.open(root);var level=level(root,owner,dim)){
            level.restoreTickets(TicketSavedData.stockTickets(owner.stockChunkTickets(dim)).tickets());
            TicketedStockReadinessTest.install(level,CENTER);
        }
        byte[] first,last,cut;
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var level=level(root,owner,dim)){
            var input=owner.prepareStockChunkTickets(dim);check(input.data().equals(emptyInitial()),"empty fixture initial portal differs");
            var loaded=TicketSavedData.stockTickets(input.data());
            var writer=TicketSavedData.portalSave(input,loaded).orElseThrow();
            level.restoreTickets(loaded.tickets());TicketedStockReadinessTest.install(level,CENTER);
            level.ageTickets(true);owner.rescueTick(10);writer.checkpoint(level.portalTicketTimers());
            check(owner.stockChunkTickets(dim).equals(emptyFirst()),"native zero countdown shape differs");first=Files.readAllBytes(path);
            level.ageTickets(true);check(level.portalTicketTimers().isEmpty(),"final portal did not expire");
            owner.rescueTick(11);writer.checkpoint(level.portalTicketTimers());
            check(owner.stockChunkTickets(dim).equals(data()),"native empty tickets field not omitted");last=Files.readAllBytes(path);
            cut=Files.readAllBytes(logs.resolve("journal-1.bin"));
        }
        byte[] after=Files.readAllBytes(logs.resolve("journal-1.bin"));
        check(after.length>=cut.length&&Arrays.equals(cut,Arrays.copyOf(after,cut.length)),"empty synced ticket prefix lost");
        Files.write(logs.resolve("journal-1.bin"),cut);
        return new EmptyCut(first,last);
    }
    public static void verifyEmpty(Path root,SavedWorldStart owner)throws IOException{
        String dim=DIMS.getFirst();open(root,owner,dim);
        var input=owner.prepareStockChunkTickets(dim);var loaded=TicketSavedData.stockTickets(input.data());
        check(input.data().equals(data())&&loaded.tickets().isEmpty()&&loaded.skipped()==0
                &&TicketSavedData.portalSave(input,loaded).isPresent(),"cold native empty ticket owner differs");
    }
    public record Cuts(Map<String,byte[]> first,Map<String,byte[]> last){}
    public static Cuts produce(Path root,Path logs)throws Exception{
        var first=new LinkedHashMap<String,byte[]>();var last=new LinkedHashMap<String,byte[]>();
        byte[] cut;
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            var levels=new ArrayList<TicketedStockLevel>();var writers=new ArrayList<SavedWorldStart.StockTicketSave>();
            try{
                for(String dim:DIMS){
                    var level=level(root,owner,dim);levels.add(level);
                    var input=owner.prepareStockChunkTickets(dim);check(input.data().equals(initial()),"initial stock ticket bytes differ");
                    var loaded=TicketSavedData.stockTickets(input.data());
                    var writer=TicketSavedData.portalSave(input,loaded).orElseThrow();writers.add(writer);
                    level.restoreTickets(loaded.tickets());level.ageTickets(false);
                    check(level.portalTicketTimers().equals(Map.of(CENTER.pack(),1L)),"frozen portal counter changed");
                    TicketedStockReadinessTest.install(level,CENTER);
                    level.ageTickets(true);check(level.portalTicketTimers().equals(Map.of(CENTER.pack(),0L)),"zero timer not preserved");
                    level.portalTicket(SECOND);
                    var path=root.resolve(key(dim));byte[] original=Files.readAllBytes(path);
                    check(owner.stockChunkTickets(dim).equals(initial()),"portal graph wrote before checkpoint");
                    owner.rescueTick(10);writer.checkpoint(level.portalTicketTimers());
                    check(owner.stockChunkTickets(dim).equals(first()),"first native portal record order differs");
                    first.put(key(dim),Files.readAllBytes(path));check(!Arrays.equals(original,first.get(key(dim))),"first physical file not changed");
                }
                for(int i=0;i<DIMS.size();i++){
                    var dim=DIMS.get(i);var level=levels.get(i);
                    level.ageTickets(true);check(level.portalTicketTimers().equals(Map.of(SECOND.pack(),300L)),"expired portal remained or unready timer aged");
                    level.portalTicket(THIRD);
                    owner.rescueTick(40);writers.get(i).checkpoint(level.portalTicketTimers());
                    check(owner.stockChunkTickets(dim).equals(last()),"last native portal record order differs");
                    last.put(key(dim),Files.readAllBytes(root.resolve(key(dim))));
                    check(!Arrays.equals(first.get(key(dim)),last.get(key(dim))),"final physical file not changed");
                }
                cut=Files.readAllBytes(logs.resolve("journal-1.bin"));
            }finally{for(var level:levels)level.close();}
        }
        byte[] after=Files.readAllBytes(logs.resolve("journal-1.bin"));
        check(after.length>=cut.length&&Arrays.equals(cut,Arrays.copyOf(after,cut.length)),"synced stock ticket journal prefix lost");
        // Simulate interruption at the actual synced cut before any
        // unrelated orderly shutdown drain in this disposable fixture.
        Files.write(logs.resolve("journal-1.bin"),cut);
        return new Cuts(Collections.unmodifiableMap(first),Collections.unmodifiableMap(last));
    }
    public static void verify(Path root,SavedWorldStart owner,Map<String,CompoundTag> expected)throws IOException{
        for(String dim:DIMS){
            open(root,owner,dim);
            var input=owner.prepareStockChunkTickets(dim);
            check(input.data().equals(expected.get(key(dim))),"cold ticket data differs "+dim);
            var restored=TicketSavedData.stockTickets(input.data());
            check(restored.skipped()==0&&TicketSavedData.portalSave(input,restored).isPresent(),"cold physical owner read-only or partial");
            var actual=new LinkedHashMap<Long,Long>();int forced=0;
            for(var ticket:restored.tickets()){
                if(ticket.ticket().type()==Type.FORCED){
                    check(ticket.position().equals(FORCED)&&ticket.ticket().level()==31,"cold forced anchor changed");
                    forced++; // preserved existing owner only, never activate a new ticket
                }else{
                    check(ticket.ticket().type()==Type.PORTAL&&ticket.ticket().level()==30,"cold portal kind changed");
                    actual.put(ticket.position().pack(),ticket.ticket().ticksLeft());
                }
            }
            check(forced==1,"missing retained forced anchor");
            var wanted=input.data().equals(first())?Map.of(CENTER.pack(),0L,SECOND.pack(),300L):
                    Map.of(SECOND.pack(),300L,THIRD.pack(),300L);
            check(actual.equals(wanted),"cold exact portal counter map differs");
        }
    }
}
