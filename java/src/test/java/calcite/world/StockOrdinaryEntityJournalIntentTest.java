package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.file.StandardOpenOption.*;

/** Actual held stock rescue owner, exact physical entity cut, native age
 * transcript and cold journal recovery. No new save admission. */
public final class StockOrdinaryEntityJournalIntentTest {
    private static final String ENTITIES="dimensions/minecraft/overworld/entities";
    private static final ChunkPos A=new ChunkPos(0,0), CLEAR=new ChunkPos(1,0), B=new ChunkPos(32,0),
            NEIGHBOR=new ChunkPos(2,0), ABSENT=new ChunkPos(64,0);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    @FunctionalInterface interface Attempt {void run()throws IOException;}
    private static void refuses(Attempt action,String reason)throws IOException{
        try{action.run();throw new AssertionError("accepted "+reason);}
        catch(IOException expected){check(expected.getMessage().contains(reason),expected.toString());}
    }
    private static CompoundTag item(ChunkPos at,int age){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:item"));f.put("UUID",new IntArrayTag(new int[]{0,1811,0,at.x()+1}));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()*16+8.5),new DoubleTag(64),new DoubleTag(8.5))));
        f.put("NoGravity",new ByteTag((byte)1));
        var stack=new LinkedHashMap<String,Tag>();stack.put("id",new StringTag("minecraft:stone"));stack.put("count",new IntTag(4));
        f.put("Item",new CompoundTag(stack));f.put("Health",new ShortTag((short)5));
        f.put("Age",new ShortTag((short)age));f.put("PickupDelay",new ShortTag((short)0));
        return new CompoundTag(f);
    }
    private static byte[] raw(Path dir,ChunkPos at)throws IOException{
        try(var r=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return r.readJournalRecord(at).orElseThrow();}
    }
    private static byte[] framed(byte[] packed){
        return packed==null?new byte[0]:ByteBuffer.allocate(5+packed.length).putInt(packed.length+1).put((byte)2).put(packed).array();
    }
    private static String agePhase(Path dir,String phase)throws IOException{
        var disk=new ItemEntityAnvil(dir);var s=new StringBuilder(phase);
        for(var p:List.of(A,B))s.append('\t').append(((ShortTag)disk.read(p).entities().getFirst().children().get("Age")).value());
        return s.append('\n').toString();
    }
    private static Map<ChunkPos,ItemEntityAnvil.Snapshot> snapshot(ItemEntityAnvil store,List<ChunkPos> positions)throws IOException{
        var result=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        for(var p:positions)result.put(p,store.read(p));return result;
    }
    private static void exact(List<RescueJournalFrames.Record> rows,long tick,Map<ChunkPos,byte[]> wanted){
        check(rows.size()==wanted.size(),"wrong ordinary entity record count");
        int i=0;for(var e:wanted.entrySet()){
            var r=rows.get(i++);var p=e.getKey();
            check(r.kind()==1&&r.tick()==tick&&r.key().equals(ENTITIES+"/c."+p.x()+"."+p.z()+".chunk")
                    &&Arrays.equals(r.payload(),e.getValue()),"wrong exact framed intent "+p);
        }
    }
    private static List<RescueJournalFrames.Batch> batches(Path log)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(log));
        check(parsed.problem()==null&&parsed.torn()==0,"actual journal torn");
        return parsed.batches();
    }
    private static void run(Path root)throws Exception{
        Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        var dir=world.resolve(ENTITIES);var disk=new ItemEntityAnvil(dir);
        var initial=Map.of(A,List.of(item(A,10)),B,List.of(item(B,20)),CLEAR,List.of(item(CLEAR,8)),NEIGHBOR,List.of(item(NEIGHBOR,42)));
        disk.write(snapshot(disk,List.of(A,CLEAR,B,NEIGHBOR)),initial,1,()->{});
        var r0=dir.resolve(A.regionFilename());var r1=dir.resolve(B.regionFilename());
        byte[] old0=Files.readAllBytes(r0),old1=Files.readAllBytes(r1),neighbor=raw(dir,NEIGHBOR);
        Path log=logs.resolve("journal-1.bin");String transcript;
        Map<ChunkPos,byte[]> last=new LinkedHashMap<>();
        try(var ch=FileChannel.open(world.resolve("session.lock"),CREATE,WRITE);var lock=ch.lock()){
            var journal=StockWorldRescue.open(world,logs,"world",16L<<20,lock);
            try(journal){
                var typed=journal.ordinaryEntityJournal(ENTITIES);var store=new ItemEntityAnvil(dir,typed);
                journal.tick(29);byte[] beforeLog=Files.readAllBytes(log);var writes=new AtomicInteger();
                var prior=snapshot(store,List.of(B,ABSENT,CLEAR,A));var next=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
                next.put(B,List.of(item(B,21)));next.put(ABSENT,List.of());next.put(CLEAR,List.of());next.put(A,List.of(item(A,11)));
                var cut=store.capture(prior,next,7);var stale=store.capture(prior,next,7);
                var wanted=new LinkedHashMap<ChunkPos,byte[]>();cut.journalRecords().forEach((p,z)->wanted.put(p,framed(z)));
                var intent=cut.journalIntent();check(intent!=null&&List.copyOf(wanted.keySet()).equals(List.of(A,CLEAR,B))&&wanted.get(CLEAR).length==0,"wrong clear/absent intent");
                exact(intent.recordsAt(29),29,wanted);
                refuses(()->journal.ordinaryEntityJournal(ENTITIES).append(intent),"foreign");
                var preview=intent.recordsAt(29);Arrays.fill(preview.getFirst().payload(),(byte)0);
                next.put(A,List.of(item(A,13)));next.put(B,List.of(item(B,23)));prior.clear();
                journal.tick(31);
                exact(intent.recordsAt(31),31,wanted);
                check(Arrays.equals(beforeLog,Files.readAllBytes(log))&&Arrays.equals(old0,Files.readAllBytes(r0))
                        &&Arrays.equals(old1,Files.readAllBytes(r1))&&Files.notExists(dir.resolve(ABSENT.regionFilename())),
                        "capturing or rebinding intent modified physical sources");
                transcript=agePhase(dir,"held");
                var physical=store.publish(cut,()->{
                    try{
                        var frame=batches(log);check(frame.size()==1&&frame.getFirst().tick()==31,"journal not durable before physical begin");
                        exact(frame.getFirst().records(),31,wanted);
                    }catch(IOException e){throw new java.io.UncheckedIOException(e);}
                    writes.incrementAndGet();
                });
                var receipt=physical.journalReceipt();
                check(receipt!=null&&receipt.matches(intent)&&receipt.frameTick()==31
                        &&receipt.generation()==journal.captureTerrainGeneration(),"actual physical receipt lost journal identity");
                exact(receipt.records(),31,wanted);
                refuses(()->typed.append(intent),"already issued");
                refuses(()->physical.accept(stale),"foreign, stale");
                var accepted=physical.accept(cut);
                refuses(()->physical.accept(cut),"already accepted");
                refuses(()->store.publish(stale,writes::incrementAndGet),"stale");
                check(writes.get()==1&&accepted.get(A).entities().equals(List.of(item(A,11)))&&accepted.get(B).entities().equals(List.of(item(B,21)))
                        &&Arrays.equals(raw(dir,A),wanted.get(A))&&Arrays.equals(raw(dir,B),wanted.get(B))
                        &&store.read(CLEAR).digest().isEmpty()&&store.read(ABSENT).digest().isEmpty(),"wrong accepted physical cut");
                transcript+=agePhase(dir,"accepted");
                // The younger captures remain the caller's responsibility;
                // they have not leaked into the held generation.
                journal.tick(33);store.write(accepted,next,9,writes::incrementAndGet);
                transcript+=agePhase(dir,"cold");
                for(var p:List.of(A,B))last.put(p,raw(dir,p));
                var frame=batches(log);check(frame.size()==2,"younger scalar append missing");
                exact(frame.get(1).records(),33,last);
                // Native entity batches are not checksum-deduplicated.
                journal.tick(34);store.write(Map.of(A,store.read(A)),Map.of(A,next.get(A)),10,writes::incrementAndGet);
                var again=batches(log);check(again.size()==3,"identical entity record was dropped");
                exact(again.getLast().records(),34,Map.of(A,last.get(A)));
                var no=store.capture(Map.of(ABSENT,store.read(ABSENT)),Map.of(ABSENT,List.of()),11);
                var noReceipt=store.publish(no,writes::incrementAndGet);
                check(no.journalIntent()==null&&noReceipt.journalReceipt()==null&&noReceipt.accept(no).get(ABSENT).digest().isEmpty()
                        &&writes.get()==3&&batches(log).size()==3,"absent empty cut created a journal/physical write");
                // A real closed journal cannot certify a physical publish.
                var blocked=store.capture(Map.of(A,store.read(A)),Map.of(A,List.of(item(A,99))),12);
                byte[] held=Files.readAllBytes(log);byte[] exactMca=Files.readAllBytes(r0);
                journal.close();
                refuses(()->store.publish(blocked,writes::incrementAndGet),"journal is closed");
                check(Arrays.equals(held,Files.readAllBytes(log))&&Arrays.equals(exactMca,Files.readAllBytes(r0))&&writes.get()==3,
                        "failed durable append permitted physical publication");
            }
            // Rewind both MCA files, preserving the actual committed journal.
            // The cold ordinary recovery owner must recover the exact final
            // two bodies and the earlier clear without modifying the neighbor.
            Files.write(r0,old0);Files.write(r1,old1);
            try(var recovered=StockWorldRescue.open(world,logs,"world",16L<<20,lock)){
                var cold=new ItemEntityAnvil(dir);
                for(var p:List.of(A,B))check(Arrays.equals(raw(dir,p),last.get(p)),"cold recovery entity bytes differ "+p);
                check(Arrays.equals(raw(dir,NEIGHBOR),neighbor)&&cold.read(CLEAR).digest().isEmpty()
                        &&cold.read(ABSENT).digest().isEmpty()&&Files.notExists(dir.resolve(ABSENT.regionFilename())),"cold clear/neighbor/noop changed");
            }
        }
        try(var in=StockOrdinaryEntityJournalIntentTest.class.getResourceAsStream("/calcite/runtime/stock-entity-checkpoint-native.tsv")){
            check(in!=null&&Arrays.equals(transcript.getBytes(java.nio.charset.StandardCharsets.UTF_8),in.readAllBytes()),
                    "native held/accepted/cold entity ages differ");
        }
        check(transcript.endsWith(agePhase(dir,"cold")),"actual recovered native age receipt differs");
        System.out.println("ordinary entity journal intent: 3 ordered native-framed rows, clear+absent, rebound 29→31; exact 3 physical frames (identical row retained), real closed-journal refusal, native age transcript and 2 rewound region recovery exact");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("ordinary-entity-journal-intent");
        try{run(root);}finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
