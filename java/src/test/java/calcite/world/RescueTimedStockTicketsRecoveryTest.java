package calcite.world;

import calcite.runtime.StockTimedTicketFixture;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Native timed recovery of actual existing stock dimension portal-timer files. */
public final class RescueTimedStockTicketsRecoveryTest {
    private static final List<String> DIMS=StockTimedTicketFixture.DIMS;
    private static final List<String> KEYS=DIMS.stream().map(StockTimedTicketFixture::key).toList();
    private static final String FIRST=KEYS.getFirst(),LAST=KEYS.getLast(),LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,
                           Map<String,byte[]> old,Map<String,byte[]> next,List<String> older,List<String> writeOrder,
                           Map<String,byte[]> terrain){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-tickets");
        try{
            empty(root.resolve("empty-physical"));
            var source=fixture(root.resolve("source"));
            direct(root.resolve("direct"),copy(source,root.resolve("direct")));
            resumed(root.resolve("resume"),copy(source,root.resolve("resume")),false);
            resumed(root.resolve("partial"),copy(source,root.resolve("partial")),true);
            for(String kind:List.of("level","type","alias","negative","overflow","zero-explicit","numeric","position","duplicate","forced-counter",
                    "forced-cut","journal-forced","unknown-field","row-extra","bound","custom-path","empty","missing","all","global-pin",
                    "dimension-pin","dimension-pin-resume","unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness"))
                refused(root.resolve(kind),copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedStockTicketsRecoveryTest: real 3 stock-dimension portal graph owner / six physical checkpoints + last-portal empty file; exact forced anchor, earlier/equal/later, copy/cold and interrupted resume, no dimension/provider authority change; 28 exact integrity controls");
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static CompoundTag data(byte[] bytes)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static Map<String,byte[]> regions(Path world)throws IOException{
        var out=new LinkedHashMap<String,byte[]>();
        for(String dim:DIMS){
            var file=world.resolve("dimensions/"+dim.replace(':','/')+"/region/r.0.0.mca");
            out.put(world.relativize(file).toString().replace('\\','/'),Files.readAllBytes(file));
        }
        return out;
    }
    private static void empty(Path parent)throws Exception{
        var world=Files.createDirectories(parent.resolve("world"));var logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);var path=world.resolve(FIRST);
        Files.createDirectories(path.getParent());Files.write(path,packed(StockTimedTicketFixture.emptyInitial()));
        var cuts=StockTimedTicketFixture.empty(world,logs);
        var log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==2,"empty checkpoint journal differs");
        var first=read.batches().getFirst().records();var last=read.batches().getLast().records();
        check(first.size()==1&&last.size()==1&&first.getFirst().key().equals(FIRST)&&last.getFirst().key().equals(FIRST)
                &&Arrays.equals(first.getFirst().payload(),cuts.first())&&Arrays.equals(last.getFirst().payload(),cuts.last()),
                "empty on-disk ticket journal after-images differ");
        Files.write(path,cuts.first());Files.setLastModifiedTime(path,FileTime.fromMillis(98_000));
        var mark=world.resolve("rescue-past-"+read.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        var p=OfflineWorldRecovery.preview(world,logs,"world");
        check(p.files()==1&&p.older().isEmpty()&&p.timedFiles().equals(Map.of(FIRST,SavedWorldWritePlan.digest(cuts.first()))),"empty current ticket witness differs");
        var copy=parent.resolve("private");
        check(OfflineWorldRecovery.recover(world,logs,copy,"world",120).files()==1,"empty private count");
        try(var owner=SavedWorldStart.open(copy)){
            StockTimedTicketFixture.verifyEmpty(copy,owner);
            check(Arrays.equals(cuts.last(),Files.readAllBytes(copy.resolve(FIRST))),"empty private raw body differs");
        }
        check(Arrays.equals(cuts.first(),Files.readAllBytes(path))&&Arrays.equals(journal,Files.readAllBytes(log)),"empty private recovery changed source");
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            StockTimedTicketFixture.verifyEmpty(world,owner);
            check(Arrays.equals(cuts.last(),Files.readAllBytes(path)),"empty cold raw body differs");
        }
        try(var list=Files.list(logs)){
            var archive=list.filter(pth->pth.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
            check(Arrays.equals(cuts.first(),Files.readAllBytes(archive.resolve("replaced").resolve(FIRST)))
                    &&Arrays.equals(journal,Files.readAllBytes(archive.resolve(LOG))),"empty original raw witness differs");
        }
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        // The common physical fixture has a named stock Nether-type
        // realm. Use the three native stock names before opening any
        // owner; the Nether body is the same actual Anvil fixture.
        var wgs=world.resolve("data/minecraft/world_gen_settings.dat");
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(wgs));
        var envelope=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());
        var settings=new LinkedHashMap<>(((CompoundTag)envelope.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)settings.get("dimensions")).children());
        dims.put("minecraft:the_nether",dims.remove("fixture:deep"));
        settings.put("dimensions",new CompoundTag(dims));envelope.put("data",new CompoundTag(settings));
        Files.write(wgs,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(envelope)))));
        Files.move(world.resolve("dimensions/fixture/deep"),world.resolve("dimensions/minecraft/the_nether"));
        StockTimedTicketFixture.seedEnd(world);
        for(String key:KEYS){var path=world.resolve(key);Files.createDirectories(path.getParent());Files.write(path,packed(StockTimedTicketFixture.initial()));}
        StockTimedTicketFixture.warm(world);
        var cuts=StockTimedTicketFixture.produce(world,logs);
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log),level=Files.readAllBytes(world.resolve("level.dat"));
        var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==6,
                "physical ticket-only cut not six frames: "+parsed.batches().stream().flatMap(b->b.records().stream()).map(RescueJournalFrames.Record::key).toList());
        var first=new LinkedHashMap<String,byte[]>();var latest=new LinkedHashMap<String,byte[]>();
        for(var frame:parsed.batches()){
            check(frame.records().size()==1,"ticket checkpoint not independent");
            var row=frame.records().getFirst();first.putIfAbsent(row.key(),row.payload());latest.put(row.key(),row.payload());
        }
        check(first.keySet().equals(Set.copyOf(KEYS))&&latest.keySet().equals(first.keySet()),"unexpected saved file in ticket cut");
        for(int i=0;i<KEYS.size();i++){
            var key=KEYS.get(i);byte[] old=cuts.first().get(key),next=cuts.last().get(key);
            check(Arrays.equals(old,first.get(key))&&Arrays.equals(next,latest.get(key)),"journal body not exact actual ticket cut");
            Files.write(world.resolve(key),old);Files.setLastModifiedTime(world.resolve(key),FileTime.fromMillis(98_000+i*1000));
        }
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,level,cuts.first(),cuts.last(),List.of(LAST),
                latest.keySet().stream().filter(k->!k.equals(LAST)).toList(),regions(world));
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.level,
                f.old,f.next,f.older,f.writeOrder,f.terrain);
    }
    private static void copyTree(Path source,Path target)throws IOException{
        try(var walk=Files.walk(source)){
            for(var p:walk.sorted().toList()){
                var dst=target.resolve(source.relativize(p));
                if(Files.isDirectory(p))Files.createDirectories(dst);
                else Files.copy(p,dst,StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==2&&p.records()==0&&p.older().equals(f.older),"native exact ticket mtime selection differs");
        check(p.timedFiles().size()==f.old.size(),"missing original ticket digest");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"ticket digest differs");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        var expected=new LinkedHashMap<String,CompoundTag>();
        for(var key:KEYS){
            var bytes=(f.older.contains(key)?f.old:f.next).get(key);
            check(Arrays.equals(bytes,Files.readAllBytes(world.resolve(key))),"wrong raw ticket after-image");
            expected.put(key,data(bytes));
        }
        StockTimedTicketFixture.verify(world,owner,expected);
        for(var row:f.terrain.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(world.resolve(row.getKey()))),"ticket cold owner changed physical terrain");
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level identity changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"original journal changed");
        var witness=Files.readString(archive.resolve("timed-past.bin"));check(witness.contains("chunk-tickets-sha256="),"ticket witness checksum missing");
        for(var row:f.old.entrySet()){
            check(witness.contains("ticket="+SavedWorldWritePlan.digest(row.getValue())+" "+row.getKey()+"\n"),"ticket witness row differs");
            check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"original ticket before-image differs");
        }
        for(var key:f.terrain.keySet())check(Files.notExists(archive.resolve("replaced").resolve(key)),"ticket-only attempt kept terrain unexpectedly");
        return archive;
    }
    private static void direct(Path parent,Fixture f)throws Exception{
        preview(f);var copy=parent.resolve("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==2,"private ticket count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        for(var row:f.old.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"private copy mutated original");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"missing timed ticket attempt");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var applied=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.equals(f.world.resolve(f.writeOrder.get(1))))throw new IOException("fixture interrupted before second ticket");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&applied.older().equals(f.older),"completed selection changed");
            }catch(IOException failure){if(!interrupt||!failure.getMessage().contains("fixture interrupted"))throw failure;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Path parent,Fixture f,boolean interrupt)throws Exception{
        var p=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,p,attempt,interrupt);
        var first=f.writeOrder.getFirst();
        if(interrupt){
            check(Arrays.equals(f.next.get(first),Files.readAllBytes(f.world.resolve(first))),"first ticket not durable before interruption");
            var second=f.writeOrder.get(1);check(Arrays.equals(f.old.get(second),Files.readAllBytes(f.world.resolve(second))),"second ticket was published early");
        }else{
            Files.write(f.world.resolve(first),f.old.get(first));Files.setLastModifiedTime(f.world.resolve(first),FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume changed witness");
    }
    private static byte[] changed(Fixture f,String kind)throws IOException{
        var fields=new LinkedHashMap<>(data(f.old.get(FIRST)).children());
        var rows=new ArrayList<>(((ListTag)fields.get("tickets")).elements());var portal=new LinkedHashMap<>(((CompoundTag)rows.getFirst()).children());
        var forced=new LinkedHashMap<>(((CompoundTag)rows.get(1)).children());
        switch(kind){
            case "level" -> portal.put("level",new IntTag(31));
            case "type" -> portal.put("type",new StringTag("minecraft:ender_pearl"));
            case "alias" -> portal.put("type",new StringTag("portal"));
            case "negative" -> portal.put("ticks_left",new LongTag(-1));
            case "overflow" -> portal.put("ticks_left",new LongTag(301));
            case "zero-explicit" -> portal.put("ticks_left",new LongTag(0));
            case "numeric" -> portal.put("ticks_left",new IntTag(1));
            case "position" -> portal.put("chunk_pos",new IntArrayTag(new int[]{Integer.MAX_VALUE,0}));
            case "duplicate" -> rows.add(rows.getFirst());
            case "forced-counter" -> forced.put("ticks_left",new LongTag(1));
            case "forced-cut","journal-forced" -> forced.put("chunk_pos",new IntArrayTag(new int[]{21,-20}));
            case "unknown-field" -> fields.put("extra",new IntTag(1));
            case "row-extra" -> portal.put("extra",new IntTag(1));
            case "bound" -> {for(int i=0;i<257;i++)rows.add(StockTimedTicketFixture.row("minecraft:portal",30,new ChunkPos(i+100,10),1L));}
            case "unknown","unknown-after-apply" -> portal.put("ticks_left",new LongTag(99));
            default -> throw new AssertionError(kind);
        }
        rows.set(0,new CompoundTag(portal));rows.set(1,new CompoundTag(forced));fields.put("tickets",new ListTag(10,rows));
        return packed(new CompoundTag(fields));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        String key=kind.equals("custom-path")?"dimensions/fixture/deep/data/minecraft/chunk_tickets.dat":FIRST;
        byte[] payload=kind.equals("journal-forced")?changed(f,kind):f.next.get(FIRST);
        rows.add(new RescueJournalFrames.Record(1,60,key,payload));Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(60,rows);}
    }
    private static void pin(Path dim)throws IOException{
        Files.writeString(Files.createDirectories(dim.resolve("storage")).resolve("pin.txt"),PIN);
    }
    private static void refused(Path parent,Fixture f,String kind)throws Exception{
        Path attempt=null;var path=f.world.resolve(FIRST);
        switch(kind){
            case "level","type","alias","negative","overflow","zero-explicit","numeric","position","duplicate","forced-counter",
                    "forced-cut","unknown-field","row-extra","bound" -> Files.write(path,changed(f,kind));
            case "journal-forced","custom-path" -> rewrite(f,kind);
            case "empty" -> Files.write(path,new byte[0]);
            case "missing" -> Files.delete(path);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "global-pin" -> pin(f.world);
            case "dimension-pin" -> pin(f.world.resolve("dimensions/minecraft/the_end")); // even retained dimension, no region record
            case "dimension-pin-resume","unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("dimension-pin-resume"))pin(f.world.resolve("dimensions/minecraft/the_nether"));
                else if(kind.equals("unknown"))Files.write(path,changed(f,kind));
                else if(kind.equals("unknown-retained"))Files.write(f.world.resolve(LAST),f.next.get(LAST));
                else if(kind.equals("witness")){
                    var file=attempt.resolve("timed-past.bin");Files.writeString(file,Files.readString(file).replace(
                            SavedWorldWritePlan.digest(f.old.get(FIRST)),SavedWorldWritePlan.digest(f.next.get(FIRST))));
                }else{
                    apply(f,p,attempt,false);Path kept=attempt.resolve("replaced").resolve(FIRST);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.next.get(FIRST));
                    else Files.write(path,changed(f,kind));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var current=new LinkedHashMap<String,byte[]>();for(String key:KEYS)if(Files.exists(f.world.resolve(key)))current.put(key,Files.readAllBytes(f.world.resolve(key)));
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("private"),"world",120));
            check(Files.notExists(parent.resolve("private")),"refusal created private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(String key:KEYS){
            var file=f.world.resolve(key);check(current.containsKey(key)==Files.exists(file),"refused ticket presence changed");
            if(current.containsKey(key))check(Arrays.equals(current.get(key),Files.readAllBytes(file)),"refused ticket changed");
        }
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused journal changed");
        for(var row:f.terrain.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"refusal changed region bytes");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed ticket state admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
