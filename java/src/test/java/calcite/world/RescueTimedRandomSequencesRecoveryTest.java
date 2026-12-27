package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.runtime.StockRandomCommand;
import calcite.wire.PlayChatPresentation;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Timed cold recovery of the actual canonical stock random sequence saver. */
public final class RescueTimedRandomSequencesRecoveryTest {
    private static final String QUEST="minecraft:quest",OTHER="demo:other";
    // Pinned 26.4.1 rows, random-sequences-26.4.1.tsv:
    // world seed 42; effective seed -7 when world contribution is off.
    private record Probe(String id,List<Integer> values,long low,long high){}
    private static final List<Probe> EARLY=List.of(
            new Probe(QUEST,List.of(268,647,258,941,297,728,824,395),-5628525174044333291L,-2854069079181409904L),
            new Probe(OTHER,List.of(589,393,533,191,739,369,25,241),4391193824045266045L,3429670518422476474L));
    private static final List<Probe> LATE=List.of(
            new Probe(QUEST,List.of(596,279,852,940,98,637,116,616),-2732844955030759322L,756738046219965581L),
            new Probe(OTHER,List.of(957,992,12,954,876,592,248,686),1122863952485159194L,4697033991887468038L));
    // Source-derived from native unmixed(-7), mix_stafford13,
    // eight next_raw/Lemire bound-1000 turns with no name contribution.
    private static final List<Probe> UNNAMED=List.of(
            new Probe(QUEST,List.of(958,632,671,77,199,608,874,151),3655936650265292548L,-451701447119124552L),
            new Probe(OTHER,List.of(958,632,671,77,199,608,874,151),3655936650265292548L,-451701447119124552L));
    private enum Mode {NAMED,UNNAMED,EMPTY}
    private static final String KEY="data/minecraft/random_sequences.dat",COMMAND="data/fixture/command_storage.dat",LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final CompoundTag EARLY_COMMAND=new CompoundTag(Map.of("turn",new IntTag(1))),
            LATE_COMMAND=new CompoundTag(Map.of("turn",new IntTag(2)));
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,
                           Map<String,byte[]> old,Map<String,byte[]> next,List<String> older,CompoundTag expectedEarly,CompoundTag expectedLate){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-random-sequences");
        try{
            for(long time:List.of(98_000L,99_000L,100_000L))direct(root.resolve("time-"+time),time,Mode.NAMED);
            direct(root.resolve("empty-sequences"),98_000,Mode.EMPTY);
            direct(root.resolve("unnamed-defaults"),98_000,Mode.UNNAMED);
            resumed(root.resolve("resume"),false);
            resumed(root.resolve("mixed-command"),true);
            for(String kind:List.of("current-alias","current-numeric","current-id","flag-true","flag-int","flag-invalid","short-state","long-state",
                    "numeric-array","zero-state","unknown-field","row-extra","invalid-sequences","journal-alias","missing","empty","other","all","pinned",
                    "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedRandomSequencesRecoveryTest: 2 actual stock RNG checkpoints per fixture; exact native-derived command values/state/flags, valid empty sequences, earlier/equal/later, copy/cold/resumable mixed command, 25 exact policy/integrity refusals");
    }

    private static Fixture fixture(Path parent,long mtime,boolean mixed)throws Exception{
        return fixture(parent,mtime,mixed,Mode.NAMED);
    }
    private static Fixture fixture(Path parent,long mtime,boolean mixed,Mode mode)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var expectedEarly=state(0,true,true,EARLY);
        var expectedLate=mode==Mode.EMPTY?state(-7,false,true,List.of()):
                state(-7,false,mode==Mode.NAMED,mode==Mode.NAMED?LATE:UNNAMED);
        var old=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            SavedWorldStart.StockCommandStorage command=mixed?owner.stockCommandStorage(world):null;
            if(command!=null){owner.rescueTick(10);command.write("fixture","clock",EARLY_COMMAND);old.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            var sequence=owner.prepareStockRandomSequences();var data=sequence.values();
            check(owner.commandSeed()==42L,"unexpected physical fixture seed");
            var access=new Access(data);
            draws(access,EARLY);
            check(data.packed().equals(expectedEarly),"first native RNG state differs");
            owner.rescueTick(11);sequence.checkpoint();old.put(KEY,Files.readAllBytes(world.resolve(KEY)));
            check(!data.dirty(),"first checkpoint left RNG dirty");
            if(command!=null){owner.rescueTick(20);command.write("fixture","clock",LATE_COMMAND);next.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            // The stock authorization and dirty bit remain untouched.
            check(StockRandomCommand.execute("random value 0..999 "+QUEST,0,false,new StringTag("fixture"),access).isEmpty()
                    &&data.packed().equals(expectedEarly)&&!data.dirty(),"non-op changed sequence");
            reset(access,"random reset * -7 false "+(mode==Mode.UNNAMED?"false":"true"));
            check(!data.dirty(),"native reset alone marked clean sequence dirty");
            draws(access,mode==Mode.UNNAMED?UNNAMED:LATE);
            if(mode==Mode.EMPTY)reset(access,"random reset *"); // dirty from actual draw, clear all before checkpoint
            check(data.packed().equals(expectedLate),"second native RNG state/defaults differ");
            owner.rescueTick(21);sequence.checkpoint();next.put(KEY,Files.readAllBytes(world.resolve(KEY)));
            check(!data.dirty(),"second checkpoint left RNG dirty");
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log),level=Files.readAllBytes(world.resolve("level.dat"));
        var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==(mixed?4:2),"actual random sequence journal incomplete");
        var first=new LinkedHashMap<String,byte[]>();var latest=new LinkedHashMap<String,byte[]>();
        for(var frame:read.batches()){
            check(frame.records().size()==1,"stock random sequence checkpoint not independently journaled");
            var row=frame.records().getFirst();first.putIfAbsent(row.key(),row.payload());latest.put(row.key(),row.payload());
        }
        check(first.keySet().equals(old.keySet())&&latest.keySet().equals(next.keySet()),"unexpected stock journal owner");
        for(var row:old.entrySet())check(Arrays.equals(row.getValue(),first.get(row.getKey())),"journal not actual first saved image");
        for(var row:next.entrySet())check(Arrays.equals(row.getValue(),latest.get(row.getKey())),"journal not actual saved after-image");
        for(var row:old.entrySet()){
            Files.write(world.resolve(row.getKey()),row.getValue());
            Files.setLastModifiedTime(world.resolve(row.getKey()),FileTime.fromMillis(row.getKey().equals(KEY)?mtime:98_000));
        }
        Path mark=world.resolve("rescue-past-"+read.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,level,old,next,mtime>MARK.toMillis()?List.of(KEY):List.of(),expectedEarly,expectedLate);
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==f.old.size()-f.older.size()&&p.records()==0&&p.older().equals(f.older),"random sequence native mtime threshold differs");
        check(p.timedFiles().size()==f.old.size(),"random sequence witnesses incomplete");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"random sequence witness not exact");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        for(var key:f.old.keySet())check(Arrays.equals((f.older.contains(key)?f.old:f.next).get(key),
                Files.readAllBytes(world.resolve(key))),"wrong random sequence/command file "+key);
        var sequence=owner.prepareStockRandomSequences();
        var data=sequence.values();var expected=f.older.contains(KEY)?f.expectedEarly:f.expectedLate;
        // Reading exact low/high state is not drawing, seeding, ensuring
        // or borrowing a sequence. Even an explicit clean checkpoint
        // must leave the physical recovery result exactly untouched.
        var time=Files.getLastModifiedTime(world.resolve(KEY));
        check(!data.dirty()&&data.packed().equals(expected),"wrong exact cold RNG state");
        sequence.checkpoint();
        check(!data.dirty()&&data.packed().equals(expected)&&time.equals(Files.getLastModifiedTime(world.resolve(KEY))),
                "cold RNG read/checkpoint changed state or timestamp");
        if(f.old.containsKey(COMMAND))check(owner.stockCommandStorage(world).read("fixture","clock").equals(LATE_COMMAND),"mixed command owner differs");
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level changed");
        check(Arrays.equals((f.older.contains(KEY)?f.old:f.next).get(KEY),Files.readAllBytes(world.resolve(KEY))),"cold RNG read rewrote sequences");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;
        try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive missing");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"original journal changed");
        String witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("random-sequences-sha256=")&&witness.contains("sequence="+SavedWorldWritePlan.digest(f.old.get(KEY))+" "+KEY+"\n"),"random sequence witness differs");
        for(var row:f.old.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"original before-image differs");
        if(f.old.containsKey(COMMAND))check(witness.contains("command-storage-sha256="),"mixed command checksum missing");
        return archive;
    }
    private static void direct(Path parent,long mtime,Mode mode)throws Exception{
        var f=fixture(parent,mtime,false,mode);preview(f);
        var copy=parent.resolve("copy");
        var applied=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120);
        check(applied.files()==(mtime>MARK.toMillis()?0:1),"copy count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"copy mutated source");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"missing timed random sequence attempt");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var applied=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.getFileName().toString().equals("random_sequences.dat"))throw new IOException("fixture interrupted before random sequence");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&applied.older().equals(f.older),"incorrect completed selection");
            }catch(IOException failure){if(!interrupt||!failure.getMessage().contains("fixture interrupted"))throw failure;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Path parent,boolean mixed)throws Exception{
        var f=fixture(parent,98_000,mixed);var preview=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,preview,attempt,mixed);
        if(mixed){
            check(Arrays.equals(f.next.get(COMMAND),Files.readAllBytes(f.world.resolve(COMMAND))),"mixed command was not durable");
            check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY))),"interrupted cut wrote random sequence");
        }else{
            Files.write(f.world.resolve(KEY),f.old.get(KEY));Files.setLastModifiedTime(f.world.resolve(KEY),FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume changed witness");
    }
    private record Access(SavedRandomSequences data) implements StockRandomCommand.Access{
        public Optional<SavedRandomSequences> sequences(){return Optional.of(data);}
        public OptionalInt random(int bound){throw new AssertionError("stock sequence used global RNG");}
        public void broadcast(List<byte[]> packets){throw new AssertionError("stock value unexpectedly broadcast");}
    }
    private static void draws(Access access,List<Probe> probes)throws IOException{
        for(var probe:probes)for(int expected:probe.values){
            var result=StockRandomCommand.execute("random value 0..999 "+probe.id,2,true,new StringTag("fixture"),access).orElseThrow();
            check(result.size()==1,"missing actual random command sample packet");
            var message=(CompoundTag)PlayChatPresentation.decodeSystem(result.getFirst()).content();
            check(new StringTag("commands.random.sample.success").equals(message.children().get("translate"))
                    &&new ListTag(3,List.of(new IntTag(expected))).equals(message.children().get("with")),
                    "actual random command sample mismatch for "+probe.id);
        }
    }
    private static void reset(Access access,String command)throws IOException{
        check(StockRandomCommand.execute(command,2,false,new StringTag("fixture"),access).isPresent(),"actual random reset refused");
    }
    private static CompoundTag state(int salt,boolean world,boolean named,List<Probe> probes){
        var rows=new LinkedHashMap<String,Tag>();
        for(var probe:probes)rows.put(probe.id,new CompoundTag(Map.of("source",new LongArrayTag(new long[]{probe.low,probe.high}))));
        var fields=new LinkedHashMap<String,Tag>();fields.put("salt",new IntTag(salt));
        if(!world)fields.put("include_world_seed",new ByteTag((byte)0));
        if(!named)fields.put("include_sequence_id",new ByteTag((byte)0));
        fields.put("sequences",new CompoundTag(rows));
        return new CompoundTag(fields);
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static byte[] corrupted(String kind)throws IOException{
        var fields=new LinkedHashMap<>(state(0,true,true,EARLY).children());
        var rows=new LinkedHashMap<>(((CompoundTag)fields.get("sequences")).children());
        var row=new LinkedHashMap<>(((CompoundTag)rows.get(QUEST)).children());
        switch(kind){
            case "current-alias","journal-alias" -> {rows.put("quest",rows.remove(QUEST));}
            case "current-numeric" -> fields.put("salt",new LongTag(0));
            case "current-id" -> {rows.put("Minecraft:quest",rows.remove(QUEST));}
            case "flag-true" -> fields.put("include_world_seed",new ByteTag((byte)1));
            case "flag-int" -> fields.put("include_sequence_id",new IntTag(0));
            case "flag-invalid" -> fields.put("include_world_seed",new ByteTag((byte)-1));
            case "short-state" -> row.put("source",new LongArrayTag(new long[]{1}));
            case "long-state" -> row.put("source",new LongArrayTag(new long[]{1,2,3}));
            case "numeric-array" -> row.put("source",new IntArrayTag(new int[]{1,2}));
            case "zero-state" -> row.put("source",new LongArrayTag(new long[]{0,0}));
            case "unknown-field" -> fields.put("extra",new IntTag(1));
            case "row-extra" -> row.put("extra",new IntTag(1));
            case "invalid-sequences" -> fields.put("sequences",new ListTag(0,List.of()));
            default -> throw new AssertionError(kind);
        }
        if(rows.containsKey(QUEST))rows.put(QUEST,new CompoundTag(row));
        if(!kind.equals("invalid-sequences"))fields.put("sequences",new CompoundTag(rows));
        return packed(new CompoundTag(fields));
    }
    private static byte[] unknownBytes()throws IOException{return packed(state(0,true,true,List.of(new Probe(QUEST,List.of(),8,9))));}
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        if(kind.equals("journal-alias"))rows.add(new RescueJournalFrames.Record(1,35,KEY,corrupted("journal-alias")));
        else rows.add(new RescueJournalFrames.Record(1,35,"data/minecraft/fictional_random_sequences.dat",f.next.get(KEY)));
        Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(35,rows);}
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent,kind.equals("unknown-retained")?100_000:98_000,false);Path attempt=null;
        switch(kind){
            case "current-alias","current-numeric","current-id","flag-true","flag-int","flag-invalid","short-state","long-state",
                    "numeric-array","zero-state","unknown-field","row-extra","invalid-sequences" -> Files.write(f.world.resolve(KEY),corrupted(kind));
            case "journal-alias","other" -> rewrite(f,kind);
            case "missing" -> Files.delete(f.world.resolve(KEY));
            case "empty" -> Files.write(f.world.resolve(KEY),new byte[0]);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "pinned" -> Files.writeString(Files.createDirectories(f.world.resolve("storage")).resolve("pin.txt"),
                    "calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n");
            case "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown"))Files.write(f.world.resolve(KEY),unknownBytes());
                else if(kind.equals("unknown-retained"))Files.write(f.world.resolve(KEY),f.next.get(KEY));
                else if(kind.equals("witness")){
                    var witness=attempt.resolve("timed-past.bin");Files.writeString(witness,Files.readString(witness).replace(
                            SavedWorldWritePlan.digest(f.old.get(KEY)),SavedWorldWritePlan.digest(f.next.get(KEY))));
                }else{
                    apply(f,p,attempt,false);
                    Path kept=attempt.resolve("replaced").resolve(KEY);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.next.get(KEY));
                    else Files.write(f.world.resolve(KEY),unknownBytes());
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var path=f.world.resolve(KEY);byte[] prior=Files.exists(path)?Files.readAllBytes(path):null;
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("copy"),"world",120));
            check(Files.notExists(parent.resolve("copy")),"refusal created copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(prior==null?Files.notExists(path):Arrays.equals(prior,Files.readAllBytes(path)),"refused random sequence changed");
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused random sequence journal changed");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed random sequence state admitted");}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
