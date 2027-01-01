package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual canonical fixed saved-data owner; complete healthy durable cut. */
public final class StockOrdinaryAncillaryReadyTest {
    private static final List<String> NAMES=List.of("scheduled_events","random_sequences","stopwatches");
    private static final List<String> KEYS=NAMES.stream().map(n->"data/minecraft/"+n+".dat").toList();
    private record Owners(SavedWorldStart.StockFunctionSchedule schedule,SavedWorldStart.StockRandomSequenceSave sequences,
                          SavedWorldStart.StockStopwatchSave watches){}
    private record Fixture(Path world,Path logs){}
    private record Run(List<List<byte[]>> cuts,int forces){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static byte[] raw(Fixture f,int i)throws IOException{return Files.readAllBytes(f.world.resolve(KEYS.get(i)));}
    private static List<byte[]> images(Fixture f)throws IOException{
        var rows=new ArrayList<byte[]>();for(int i=0;i<3;i++)rows.add(raw(f,i));return List.copyOf(rows);
    }
    private static void same(List<byte[]> a,List<byte[]> b,String why){
        for(int i=0;i<3;i++)check(Arrays.equals(a.get(i),b.get(i)),why+" "+KEYS.get(i));
    }
    private static List<RescueJournalFrames.Batch> frames(Fixture f)throws IOException{
        var out=new ArrayList<RescueJournalFrames.Batch>();
        try(var entries=Files.list(f.logs)){
            for(var path:entries.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted().toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(path));
                check(read.problem()==null&&read.torn()==0,"complete actual saved-data journal");out.addAll(read.batches());
            }
        }
        return List.copyOf(out);
    }
    private static List<RescueJournalFrames.Batch> ancillary(Fixture f,long tick)throws IOException{
        return frames(f).stream().filter(b->b.tick()==tick&&b.records().stream().anyMatch(r->KEYS.contains(r.key()))).toList();
    }
    private static CompoundTag body(byte[] raw)throws IOException{
        return (CompoundTag)ChunkSidecarNbt.read(AnvilCompression.GZIP.decompress(raw)).children().get("data");
    }
    private static void event(Owners o,String name,long tick,SavedScheduledFunctions.Kind kind){
        o.schedule.events().schedule(kind==SavedScheduledFunctions.Kind.FUNCTION_TAG?"#"+name:name,tick,new SavedScheduledFunctions.Callback(kind,name));
    }
    private static void mutate(Owners o,int pass)throws IOException{
        event(o,"fixture:event_"+pass,10_001+pass,pass==1?SavedScheduledFunctions.Kind.FUNCTION_TAG:SavedScheduledFunctions.Kind.FUNCTION);
        o.sequences.values().draw("fixture:loot",30+pass);
        o.watches.handedMillis(1100+pass*150L);
        check(o.watches.create("fixture:watch_"+pass),"actual new stock stopwatch");
    }
    private static Owners owners(SavedWorldStart save)throws IOException{
        return new Owners(save.prepareStockFunctionSchedule(),save.prepareStockRandomSequences(),save.prepareStockStopwatches());
    }
    private static Owners bind(SavedWorldStart save)throws IOException{
        var o=owners(save);check(o.sequences.enableOrdinaryPeriodicRetry(),"existing ordinary sequence retry owner");
        save.enableOrdinaryAncillaryRetry(o.schedule,o.watches);o.watches.handedMillis(1000);o.sequences.values();
        return o;
    }
    private static Fixture fixture(Path root,Path assets)throws Exception{return fixture(root,assets,-1);}
    private static Fixture fixture(Path root,Path assets,int clean)throws Exception{
        var world=root.resolve("world");var logs=Files.createDirectories(root.resolve("rescue"));
        if(assets==null)SavedWorldStartTest.setUp(Files.createDirectory(world));
        else StockWorldInitializer.createFlat(world,assets,42);
        var f=new Fixture(world,logs);
        try(var save=SavedWorldStart.open(world)){
            var o=owners(save);if(clean!=0)event(o,"fixture:initial",10000,SavedScheduledFunctions.Kind.FUNCTION);
            o.sequences.values().draw("fixture:loot",17);
            o.watches.handedMillis(1000);if(clean!=2)check(o.watches.create("fixture:initial"),"initial stopwatch");
            o.watches.handedMillis(1050);
            o.schedule.checkpoint();o.sequences.checkpoint();o.watches.checkpoint();
        }
        for(int i=0;i<3;i++)RescueJournalPlan.validateTimedFile(KEYS.get(i),raw(f,i));
        return f;
    }
    private static void export(Fixture f,Path output,String phase)throws IOException{
        if(output==null)return;var folder=Files.createDirectories(output.resolve(phase));
        for(int i=0;i<3;i++)Files.write(folder.resolve(NAMES.get(i)+".dat"),raw(f,i));
    }
    private static void cold(Fixture f,List<byte[]> exact)throws Exception{
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            same(images(f),exact,"healthy cold physical saved data");
            var o=owners(save);o.watches.handedMillis(1000);
            check(o.schedule.events().packed().equals(body(exact.get(0)))&&o.sequences.values().packed().equals(body(exact.get(1))),
                    "cold current schedule and RNG owner");
            for(var row:((CompoundTag)body(exact.get(2)).children().get("stopwatches")).children().entrySet())
                check(o.watches.elapsedMillis(row.getKey()).orElseThrow()==((LongTag)row.getValue()).value(),"cold stopwatch owner");
        }
    }
    private static int forces(Path capture,Fixture f)throws IOException{
        int n=0;for(var event:RecordingFile.readAllEvents(capture)){
            if(!event.getEventType().getName().equals("jdk.FileForce"))continue;
            var path=Path.of(event.getString("path")).toAbsolutePath().normalize();
            if(path.getParent().equals(f.logs)&&path.getFileName().toString().matches("journal-[0-9]+\\.bin")){
                check(event.getBoolean("metaData"),"journal metadata force");n++;
            }
        }
        return n;
    }
    private static void scalar(Owners o,long now)throws IOException{
        o.schedule.checkpointPeriodic(now);o.sequences.checkpointPeriodic(now);o.watches.checkpointPeriodic(now);
    }
    private static Run healthy(Fixture f,boolean selected,Path output)throws Exception{
        var cuts=new ArrayList<List<byte[]>>();cuts.add(images(f));export(f,output,"before");
        if(output!=null)Files.copy(f.world.resolve("level.dat"),output.resolve("level.dat"),StandardCopyOption.REPLACE_EXISTING);
        var last=new ArrayList<byte[]>();var expectedTick=new long[]{0};var nextIndex=new int[]{0};var prior=new ArrayList<byte[]>();
        var capture=f.world.getParent().resolve("forces.jfr");int count;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(selected)check(save.coalesceJournaledOrdinaryRegionSync(),"existing policy");
            var o=bind(save);
            WorldTimeFiles.RandomSequenceReissueWitness witness=(attempt,tmp,target,intended)->{
                int i=nextIndex[0]++;check(attempt==1&&i<3&&target.equals(f.world.resolve(KEYS.get(i))),"ordinary exact owner move order index="+i+" attempt="+attempt+" target="+target);
                var rows=ancillary(f,expectedTick[0]);
                if(selected){
                    check(rows.size()==1&&rows.getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(KEYS),
                            "entire three-file durable intent before first physical move");
                    for(int j=0;j<3;j++){
                        var rec=rows.getFirst().records().get(j);check(rec.tick()==expectedTick[0],"native per-file tick");
                        check(Arrays.equals(raw(f,j),j<i?rec.payload():prior.get(j)),"exact older/current physical target at owner fence "+j);
                    }
                    check(Arrays.equals(rows.getFirst().records().get(i).payload(),intended),"exact held group stage payload");
                }else{
                    check(rows.size()==i+1&&rows.getLast().records().size()==1
                            &&rows.getLast().records().getFirst().key().equals(KEYS.get(i)),"existing independent scalar intent order");
                }
                check(Arrays.equals(Files.readAllBytes(tmp),intended),"actual private forced stage bytes");
                last.add(intended);
            };
            o.schedule.observeReissue(witness);o.sequences.observeReissue(witness);o.watches.observeReissue(witness);
            // Seed the existing named journal header, then record two actual
            // ready captures, excluding the earlier initial journal creation.
            save.rescueTick(20);save.stockCommandStorage(f.world).write("fixture","one",new CompoundTag(Map.of("v",new IntTag(1))));
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                for(int pass=0;pass<2;pass++){
                    expectedTick[0]=29+2*pass;nextIndex[0]=0;last.clear();prior.clear();prior.addAll(images(f));
                    save.rescueTick(expectedTick[0]);mutate(o,pass);
                    var grouped=save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,pass);
                    check(grouped==selected,"ready selection");if(!grouped)scalar(o,pass);
                    check(nextIndex[0]==3&&!o.schedule.events().dirty()&&!o.sequences.values().dirty(),"matching owner receipt retired");
                    same(images(f),last,"actual physical complete receipt");
                    cuts.add(images(f));export(f,output,pass==0?"cut":"next");
                }
                recording.stop();recording.dump(capture);
            }
            count=forces(capture,f);
            check(count==(selected?2:6),"actual journal force count "+count);
            check(save.checkpointDrainedRescue(),"healthy complete drained owner journal receipt");
        }
        cold(f,cuts.getLast());
        System.out.println("healthy "+(selected?"group":"scalar")+": 2 actual three-file cuts, "+count+" journal forces, all physical/cold bytes exact");
        return new Run(List.copyOf(cuts),count);
    }
    private static void nativeProof(Run grouped)throws IOException{
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockOrdinaryAncillaryReadyTest.class
                .getResourceAsStream("/calcite/runtime/ordinary-ancillary-ready-native.tsv"))))){
            for(int pass=0;pass<2;pass++)for(int i=0;i<3;i++){
                var fields=Objects.requireNonNull(in.readLine()).split("\t");
                var actual=AnvilCompression.GZIP.decompress(grouped.cuts.get(pass+1).get(i));
                check(fields.length==4&&fields[0].equals(pass==0?"cut":"next")&&fields[1].equals(NAMES.get(i))
                        &&Integer.parseInt(fields[2])==actual.length&&fields[3].equals(SavedWorldWritePlan.digest(actual)),
                        "actual native journal/physical/cold raw saved-data witness");
            }
            check(in.readLine()==null,"unconsumed native saved data witness");
        }
    }

    @FunctionalInterface private interface Action {void run()throws IOException;}
    private static void stale(Action action)throws IOException{
        try{action.run();}catch(IOException expected){return;}
        throw new AssertionError("stale ancillary cut accepted");
    }
    private static List<String> children(Path folder)throws IOException{
        try(var paths=Files.list(folder)){return paths.map(p->p.getFileName().toString()).sorted().toList();}
    }
    private static void capturedBeforeStage(Fixture f,boolean refused)throws Exception{
        List<byte[]> finalBytes;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(save.coalesceJournaledOrdinaryRegionSync(),"ordinary scope");
            var o=bind(save);boolean[] permit={!refused};
            if(refused)o.schedule.observeReissue((attempt,tmp,target,raw)->{
                if(!permit[0])throw new IOException("Resource temporarily unavailable");
            });
            save.rescueTick(20);save.stockCommandStorage(f.world).write("fixture","one",new CompoundTag(Map.of("v",new IntTag(1))));
            save.rescueTick(28);mutate(o,0);
            var before=images(f);var dir=f.world.resolve("data/minecraft");
            var names=children(dir);var logNames=children(f.logs);var journal=frames(f).size();
            var staleTick=save.captureOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches);
            check(staleTick!=null,"ordinary capture");
            save.rescueTick(29);stale(()->staleTick.publish(0));
            var cut=save.captureOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches);
            var competing=save.captureOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches);
            check(cut!=null&&competing!=null&&cut.keys().equals(KEYS),"three immutable files");
            var exact=cut.exact();cut.exact().getFirst()[0]^=1;
            same(cut.exact(),exact,"capture exposed mutable encoded bytes");
            same(images(f),before,"capture changed physical files");
            check(children(dir).equals(names)&&children(f.logs).equals(logNames)&&frames(f).size()==journal
                    &&o.schedule.events().dirty()&&o.sequences.values().dirty(),"capture staged, journaled or acknowledged");
            // A missing removal is a genuine native dirty mark with identical
            // packed bytes. Equality alone must not retire the younger mark.
            check(o.schedule.events().remove("fixture:absent")==0,"native marked same queue");
            o.sequences.values().draw("fixture:younger",37);
            o.watches.handedMillis(1400);check(o.watches.create("fixture:younger"),"younger watch");
            check(cut.publish(0),"original immutable generation published");
            stale(()->cut.publish(0));stale(()->competing.publish(0));
            var rows=ancillary(f,29);
            check(rows.size()==1,"single existing group held journal");
            same(rows.getFirst().records().stream().map(RescueJournalFrames.Record::payload).toList(),exact,"older captured intents");
            if(refused){check(Arrays.equals(raw(f,0),before.get(0)),"pending target changed");
                permit[0]=true;o.schedule.retryDue(1_000_000_000L);}
            same(images(f),exact,"older captured receipts");
            check(o.schedule.events().dirty()&&o.sequences.values().dirty()&&o.watches.elapsedMillis("fixture:younger").isPresent(),
                    "younger generation retired by old receipt");
            save.rescueTick(31);scalar(o,1_000_000_001L);
            finalBytes=images(f);
            check(Arrays.equals(finalBytes.get(0),exact.get(0))&&!o.schedule.events().dirty()&&
                    !Arrays.equals(finalBytes.get(1),exact.get(1))&&!Arrays.equals(finalBytes.get(2),exact.get(2)),
                    "new actual scalar generation failed");
            check(save.checkpointDrainedRescue(),"actual receipt drained");
        }
        cold(f,finalBytes);
        System.out.println("capture-only three-file cut, exact older "+(refused?"deferred":"physical")+
                " receipt, younger equal-byte timer mark and RNG/watch generation retained, stale cuts refused, cold latest");
    }
    private static void transientRetry(Fixture f)throws Exception{
        var initial=images(f);var attempts=new int[]{0};var allow=new boolean[]{false};
        List<byte[]> exact;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(save.coalesceJournaledOrdinaryRegionSync(),"retry scope");
            var o=bind(save);
            o.schedule.observeReissue((attempt,tmp,target,raw)->{
                attempts[0]++;
                if(!allow[0]){
                    var rows=ancillary(f,29);
                    check(rows.size()==1&&rows.getFirst().records().size()==3&&Arrays.equals(raw,rows.getFirst().records().getFirst().payload()),
                            "same grouped exact intent during transient reissue");
                    throw new IOException("Resource temporarily unavailable");
                }
            });
            save.rescueTick(29);mutate(o,0);
            check(save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,0),"ordinary grouped pending receipt path");
            var group=ancillary(f,29).getFirst().records();
            check(attempts[0]==2&&Arrays.equals(initial.get(0),raw(f,0))
                    &&Arrays.equals(group.get(1).payload(),raw(f,1))&&Arrays.equals(group.get(2).payload(),raw(f,2))
                    &&o.schedule.events().dirty()&&!o.sequences.values().dirty()&&!save.checkpointDrainedRescue(),
                    "independent later target acceptance and exact pending schedule");
            event(o,"fixture:younger",10100,SavedScheduledFunctions.Kind.FUNCTION);
            check(!save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,500_000_000L),"pending family incorrectly regrouped");
            o.schedule.retryDue(999_999_999L);check(attempts[0]==2,"retry before native one second deadline");
            allow[0]=true;o.schedule.retryDue(1_000_000_000L);
            check(attempts[0]==3&&Arrays.equals(raw(f,0),group.get(0).payload())&&o.schedule.events().dirty(),
                    "held exact retry acknowledged younger unhanded state");
            save.rescueTick(31);o.schedule.checkpointPeriodic(1_000_000_001L);
            check(attempts[0]==4&&!o.schedule.events().dirty()&&body(raw(f,0)).equals(o.schedule.events().packed()),
                    "same existing next scalar handed schedule");
            // The third file is healthy but already exact: prove the full
            // selection does not create/force any temporary or append before
            // the old independent two dirty files are checkpointed.
            event(o,"fixture:no_op_third",10200,SavedScheduledFunctions.Kind.FUNCTION);o.sequences.values().draw("fixture:loot",79);
            save.rescueTick(33);var before=images(f);var capture=f.world.getParent().resolve("incomplete.jfr");
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                check(!save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,1_000_000_002L),"unchanged third file staged as grouped");
                recording.stop();recording.dump(capture);
            }
            same(before,images(f),"incomplete group did not change any file");
            check(ancillary(f,33).isEmpty(),"incomplete group appended a record");
            for(var e:RecordingFile.readAllEvents(capture))if(e.getEventType().getName().equals("jdk.FileForce")){
                var path=Path.of(e.getString("path")).toAbsolutePath().normalize();
                check(!path.startsWith(f.world)&&!path.startsWith(f.logs),"incomplete cut made an unnecessary staged force");
            }
            scalar(o,1_000_000_002L);
            check(ancillary(f,33).size()==2,"old exact independent two-file fallback");
            exact=images(f);check(save.checkpointDrainedRescue(),"accepted grouped retry retained journal");
        }
        cold(f,exact);
        System.out.println("grouped actual transient schedule reissue: independent RNG/watch physical receipts, exact 1s deadline, younger unhanded state, original scalar next cut and no staged force for unchanged third file");
    }
    private static List<Integer> subset(int clean){
        return java.util.stream.IntStream.range(0,3).filter(i->i!=clean).boxed().toList();
    }
    private static void mutatePair(Owners o,int clean,int pass)throws IOException{
        if(clean!=0)event(o,"fixture:event_"+pass,10_001+pass,SavedScheduledFunctions.Kind.FUNCTION);
        if(clean!=1)o.sequences.values().draw("fixture:loot",30+pass);
        if(clean!=2){
            o.watches.handedMillis(1100+pass*150L);
            check(o.watches.create("fixture:watch_"+pass),"actual selected stock stopwatch");
        }
    }
    private static void beforeExport(Fixture f,Path output)throws IOException{
        if(output==null)return;
        export(f,output,"before");Files.copy(f.world.resolve("level.dat"),output.resolve("level.dat"));
    }
    /** Every real two-row subset, one complete journal before either
     * physical move, untouched unselected inode, exact scalar and cold. */
    private static Run healthyPair(Fixture f,int clean,boolean grouped,Path output)throws Exception{
        var cuts=new ArrayList<List<byte[]>>();cuts.add(images(f));beforeExport(f,output);
        var selected=subset(clean);var keys=selected.stream().map(KEYS::get).toList();var cleanPath=f.world.resolve(KEYS.get(clean));
        var original=Files.readAttributes(cleanPath,java.nio.file.attribute.BasicFileAttributes.class);
        var expectedTick=new long[]{0};var cursor=new int[]{0};var prior=new ArrayList<byte[]>();
        var capture=f.world.getParent().resolve("pair-forces.jfr");
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(grouped)check(save.coalesceJournaledOrdinaryRegionSync(),"ordinary subset policy");
            var o=bind(save);
            WorldTimeFiles.RandomSequenceReissueWitness witness=(attempt,tmp,target,intended)->{
                int order=cursor[0]++;check(attempt==1&&order<2&&target.equals(f.world.resolve(keys.get(order))),"ordered subset physical target "+target);
                var rows=ancillary(f,expectedTick[0]);
                if(grouped){
                    check(rows.size()==1&&rows.getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(keys),
                            "two selected rows durable before either physical move");
                    for(int j=0;j<2;j++){
                        var rec=rows.getFirst().records().get(j);check(rec.tick()==expectedTick[0],"native subset record tick");
                        check(Arrays.equals(raw(f,selected.get(j)),j<order?rec.payload():prior.get(selected.get(j))),"subset physical target order");
                    }
                    check(Arrays.equals(rows.getFirst().records().get(order).payload(),intended),"exact subset stage");
                }else check(rows.size()==order+1&&rows.getLast().records().size()==1&&rows.getLast().records().getFirst().key().equals(keys.get(order)),"scalar subset intent order");
                check(Arrays.equals(raw(f,clean),cuts.getFirst().get(clean))&&Arrays.equals(Files.readAllBytes(tmp),intended),"clean sibling or private stage differs");
            };
            o.schedule.observeReissue(witness);o.sequences.observeReissue(witness);o.watches.observeReissue(witness);
            save.rescueTick(20);save.stockCommandStorage(f.world).write("fixture","one",new CompoundTag(Map.of("v",new IntTag(1))));
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                for(int pass=0;pass<2;pass++){
                    expectedTick[0]=29+2*pass;cursor[0]=0;prior.clear();prior.addAll(images(f));
                    save.rescueTick(expectedTick[0]);mutatePair(o,clean,pass);
                    boolean selectedGroup=save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,pass);
                    check(selectedGroup==grouped,"two-row ready selection excludes clean "+KEYS.get(clean));
                    if(!selectedGroup)scalar(o,pass);
                    check(cursor[0]==2,"two exact selected receipts");
                    var current=images(f);var records=ancillary(f,expectedTick[0]).stream().flatMap(b->b.records().stream()).toList();
                    check(records.size()==2,"exact two durable records");
                    for(int j=0;j<2;j++)check(Arrays.equals(current.get(selected.get(j)),records.get(j).payload()),"exact selected physical receipt");
                    check(Arrays.equals(current.get(clean),cuts.getFirst().get(clean)),"unselected full physical bytes");
                    cuts.add(current);export(f,output,pass==0?"cut":"next");
                }
                recording.stop();recording.dump(capture);
            }
            // A singleton dirty/no-op selected row still follows the old
            // scalar route; no additional ready staging or journal append.
            save.rescueTick(33);
            if(clean!=0)o.schedule.events().remove("fixture:not_present");
            else o.sequences.values().draw("fixture:loot",83);
            var before=images(f);
            check(!save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,3),"singleton/no-op group admitted");
            same(before,images(f),"refused ready subset made a physical change");
            check(ancillary(f,33).isEmpty(),"singleton/no-op group appended a frame");
            check(save.checkpointDrainedRescue(),"complete healthy subset leaves no pending typed owner");
        }
        int count=forces(capture,f);check(count==(grouped?2:4),"actual pair force count "+count);
        var after=Files.readAttributes(cleanPath,java.nio.file.attribute.BasicFileAttributes.class);
        check(Objects.equals(original.fileKey(),after.fileKey())&&original.lastModifiedTime().equals(after.lastModifiedTime()),"clean sibling inode or mtime changed");
        cold(f,cuts.getLast());
        System.out.println("healthy "+(grouped?"group":"scalar")+" pair, omitted "+NAMES.get(clean)+": "+count+" real forces, two exact selected rows per cut and unchanged sibling/cold");
        return new Run(List.copyOf(cuts),count);
    }
    private static void nativePairProof(int omitted,Run grouped)throws IOException{
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockOrdinaryAncillaryReadyTest.class
                .getResourceAsStream("/calcite/runtime/ordinary-ancillary-ready-pairs-native.tsv"))))){
            int matched=0;var selected=subset(omitted);
            for(String line;(line=in.readLine())!=null;){
                var fields=line.split("	");
                check(fields.length==5,"native pair witness shape");
                if(Integer.parseInt(fields[0])!=omitted)continue;
                int pass=matched/2,i=selected.get(matched%2);
                var actual=AnvilCompression.GZIP.decompress(grouped.cuts.get(pass+1).get(i));
                check(fields[1].equals(pass==0?"cut":"next")&&fields[2].equals(NAMES.get(i))&&Integer.parseInt(fields[3])==actual.length&&
                        fields[4].equals(SavedWorldWritePlan.digest(actual)),"actual native ordered pair physical/cold raw witness");
                matched++;
            }
            check(matched==4,"unconsumed native pair witness");
        }
    }

    /** Existing typed pending rules apply to a subset too: middle omitted,
     * second selected physical move refuses after accepted first, no third
     * write or retry before deadline. Newer watch state survives retry. */
    private static void pairRetry(Fixture f)throws Exception{
        var initial=images(f);var attempts=new int[]{0};var allow=new boolean[]{false};List<byte[]> exact;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(save.coalesceJournaledOrdinaryRegionSync(),"pair retry authority");var o=bind(save);
            o.watches.observeReissue((attempt,tmp,target,raw)->{
                attempts[0]++;
                if(!allow[0]){
                    var group=ancillary(f,29).getFirst().records();
                    check(group.stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(KEYS.get(0),KEYS.get(2)))&&
                            Arrays.equals(raw,group.getLast().payload())&&Arrays.equals(raw(f,0),group.getFirst().payload())&&
                            Arrays.equals(raw(f,1),initial.get(1)),"accepted earlier selected row and untouched omitted middle");
                    throw new IOException("Resource temporarily unavailable");
                }
            });
            save.rescueTick(29);mutatePair(o,1,0);
            check(save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,0),"pair pending physical move");
            var group=ancillary(f,29).getFirst().records();
            check(attempts[0]==2&&Arrays.equals(raw(f,2),initial.get(2))&&!save.checkpointDrainedRescue(),"exact pending last selected row retained");
            check(o.watches.create("fixture:younger"),"new unhanded stopwatch");
            event(o,"fixture:younger",10300,SavedScheduledFunctions.Kind.FUNCTION);
            check(!save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,500_000_000L),"pending pair cannot regroup");
            o.watches.retryDue(999_999_999L);check(attempts[0]==2,"no retry before native one second deadline");
            allow[0]=true;o.watches.retryDue(1_000_000_000L);
            check(attempts[0]==3&&Arrays.equals(raw(f,2),group.getLast().payload()),"last selected row retried exact held bytes");
            check(o.watches.elapsedMillis("fixture:younger").isPresent(),"younger unhanded state lost");
            save.rescueTick(31);check(save.checkpointOrdinaryAncillaryReady(o.schedule,o.sequences,o.watches,1_000_000_001L),"next two owned rows can regroup");
            exact=images(f);check(Arrays.equals(exact.get(1),initial.get(1))&&
                    ((CompoundTag)body(exact.get(2)).children().get("stopwatches")).children().containsKey("fixture:younger"),"later pair exact and clean omitted middle");
            check(save.checkpointDrainedRescue(),"pair retry and younger cut drained");
        }
        cold(f,exact);
        System.out.println("two selected rows: earlier physical acceptance, omitted middle unchanged, refused last exact 1s reissue, younger pair regroup and cold");
    }
    private static void onlinePair(Fixture f,Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        var clean=raw(f,2);List<byte[]> exact;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"online pair policy");
            try(var owner=factory.open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                owner.handedMillis(1000);
                owner.scheduledFunctions().orElseThrow().schedule("fixture:online",10001,
                        new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:online"));
                owner.randomSequences().orElseThrow().draw("fixture:loot",29);
                save.rescueTick(29);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"online pair autosave");
                var rows=ancillary(f,29);check(rows.size()==1&&rows.getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(KEYS.subList(0,2)),
                        "actual OnlineWorldFactory did not select exactly two ready rows");
                exact=images(f);check(Arrays.equals(exact.get(2),clean),"actual online clean sibling changed");
                for(int i=0;i<2;i++)check(Arrays.equals(exact.get(i),rows.getFirst().records().get(i).payload()),"online pair physical receipt");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);check(!owner.completedTick(6000),"collect online pair metadata");
            }
        }
        cold(f,exact);
        System.out.println("actual OnlineWorldFactory two-file cut, exact selected physical rows and untouched empty watch cold");
    }

    private static void actualOnline(Fixture f,Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        List<byte[]> exact;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
            var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"actual online selected policy");
            try(var owner=factory.open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                owner.handedMillis(1000);
                owner.scheduledFunctions().orElseThrow().schedule("fixture:online",10001,
                        new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:online"));
                owner.randomSequences().orElseThrow().draw("fixture:loot",29);
                check(owner.stopwatches().orElseThrow().create("fixture:online"),"online dirty watch");
                save.rescueTick(29);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual online periodic checkpoint");
                var rows=ancillary(f,29);
                check(rows.size()==1&&rows.getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(KEYS),
                        "actual OnlineWorldFactory did not select the complete ready cut");
                exact=images(f);same(exact,rows.getFirst().records().stream().map(RescueJournalFrames.Record::payload).toList(),"actual online ready physical");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                check(!owner.completedTick(6000),"collect actual online metadata");
            }
        }
        cold(f,exact);
        System.out.println("actual OnlineWorldFactory periodic autosave selects full three-file intent and accepts healthy cold exact source");
    }
    private static void mixedOnline(Fixture f,Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"online mixed policy");
            try(var owner=factory.open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
                owner.stockGameRules().set("spawn_mobs",0);
                owner.handedMillis(1000);
                save.rescueTick(20);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"settle fixed first cut");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                for(int pass=0;pass<2;pass++){
                    long tick=40+pass;
                    var before=Files.readAllBytes(f.world.resolve("level.dat"));
                    owner.scheduledFunctions().orElseThrow().schedule("fixture:mixed_"+pass,10001+pass,
                            new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:mixed_"+pass));
                    owner.randomSequences().orElseThrow().draw("fixture:loot",(int)tick);
                    check(owner.stopwatches().orElseThrow().create("fixture:mixed_"+pass),"mixed watch dirty");
                    owner.stockGameRules().set("random_tick_speed",pass+1);
                    save.rescueTick(tick);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"online mixed autosave");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                    var batches=frames(f).stream().filter(b->b.tick()==tick).toList();
                    var keys=batches.stream().map(batch->batch.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
                    var expected=List.of("level.dat",KEYS.get(1),KEYS.get(0),"data/minecraft/game_rules.dat",KEYS.get(2));
                    check(batches.size()==1&&keys.getFirst().equals(expected),"actual mixed native order "+keys);
                    for(var row:batches.getFirst().records())
                        check(Arrays.equals(Files.readAllBytes(f.world.resolve(row.key())),row.payload()),"mixed physical row "+row.key());
                    check(Arrays.equals(before,Files.readAllBytes(f.world.resolve("level.dat_old"))),"mixed backup");
                    check(save.ordinaryOwedFamilies().isEmpty(),"healthy mixed debt");
                    owner.completedTick(6000);
                }
            }
        }
        cold(f,images(f));
        System.out.println("actual periodic mixed save_level two cuts, one ordered frame each, raw physical and cold");
    }
    private static Object bound(SavedWorldStart save,String name)throws Exception{
        var f=SavedWorldStart.class.getDeclaredField(name);f.setAccessible(true);return f.get(save);
    }
    private static void mixedRefusal(Fixture f,Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        List<byte[]> exact;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"real mixed pending policy");
            try(var owner=factory.open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
                owner.stockGameRules().set("spawn_mobs",0);owner.handedMillis(1000);
                owner.checkpointLocalWorld(); // healthy fixed-owner/ticket baselines
                var clock=(SavedWorldStart.StockClockSave)bound(save,"stockClockSave");
                var schedule=(SavedWorldStart.StockFunctionSchedule)bound(save,"ordinaryScheduleOwner");
                var sequences=(SavedWorldStart.StockRandomSequenceSave)bound(save,"ordinaryRandomSequenceOwner");
                var watches=(SavedWorldStart.StockStopwatchSave)bound(save,"ordinaryStopwatchOwner");
                var attempts=new int[4];
                clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++attempts[0]==1)throw new IOException("Resource temporarily unavailable");});
                schedule.observeReissue((attempt,tmp,target,raw)->{if(++attempts[1]<=2)throw new IOException("Resource temporarily unavailable");});
                sequences.observeReissue((attempt,tmp,target,raw)->{if(++attempts[2]<=2)throw new IOException("Resource temporarily unavailable");});
                watches.observeReissue((attempt,tmp,target,raw)->{if(++attempts[3]<=2)throw new IOException("Resource temporarily unavailable");});
                var before=images(f);var oldLevel=Files.readAllBytes(f.world.resolve("level.dat"));
                owner.scheduledFunctions().orElseThrow().schedule("fixture:pending_mixed",10101,
                        new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:pending_mixed"));
                owner.randomSequences().orElseThrow().draw("fixture:loot",44);
                check(owner.stopwatches().orElseThrow().create("fixture:pending_mixed"),"mixed deferred watch");
                check(owner.changeClock("minecraft:overworld",true,7).changed(),"mixed actual clock");
                owner.stockGameRules().set("random_tick_speed",4);
                save.rescueTick(44);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"mixed deferred production cut");
                var batches=frames(f).stream().filter(b->b.tick()==44).toList();
                var expected=List.of("level.dat","data/minecraft/world_clocks.dat",KEYS.get(1),KEYS.get(0),"data/minecraft/game_rules.dat",KEYS.get(2));
                check(batches.size()==1&&batches.getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(expected),"mixed deferred common ordered frame");
                var intended=new LinkedHashMap<String,byte[]>();for(var row:batches.getFirst().records())intended.put(row.key(),row.payload());
                check(clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==4&&Arrays.equals(attempts,new int[]{1,2,2,2}),"four physical deferred generations");
                same(images(f),before,"failed targets retained");
                check(Arrays.equals(oldLevel,Files.readAllBytes(f.world.resolve("level.dat"))),"old level retained");
                for(var key:List.of(expected.get(1),expected.get(4)))check(Arrays.equals(intended.get(key),Files.readAllBytes(f.world.resolve(key))),"healthy sibling landed "+key);
                check(!save.checkpointDrainedRescue(),"owed union not pruned");
                // The live owner changed after capture; retries must not
                // accidentally serialize it or retire its distinct dirtiness.
                owner.scheduledFunctions().orElseThrow().schedule("fixture:younger",10102,
                        new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:younger"));
                owner.randomSequences().orElseThrow().draw("fixture:loot",45);
                check(owner.stopwatches().orElseThrow().create("fixture:younger"),"younger watch");
                owner.stockGameRules().set("random_tick_speed",5);
                Thread.sleep(1100);
                owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                check(save.ordinaryOwedFamilies().isEmpty()&&!clock.hasPendingLevel(),"all debts physically accepted");
                for(var key:expected)check(Arrays.equals(intended.get(key),Files.readAllBytes(f.world.resolve(key))),"deferred retry exact old payload "+key);
                check(Arrays.equals(oldLevel,Files.readAllBytes(f.world.resolve("level.dat_old"))),"accepted backup");
                save.rescueTick(45);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"younger actual mixed cut");
                var younger=frames(f).stream().filter(b->b.tick()==45).toList();
                check(younger.size()==1,"younger retained distinct ordered cut");
                for(var row:younger.getFirst().records())check(Arrays.equals(row.payload(),Files.readAllBytes(f.world.resolve(row.key()))),"younger physical exact");
                exact=images(f);
            }
        }
        cold(f,exact);
        System.out.println("mixed native order with four physical refusals, two accepted siblings, exact named debt/backoff, younger actual cut and cold");
    }
    public static void main(String... args)throws Exception{
        var root=Files.createTempDirectory("stock-ancillary-ready");
        try{
            try{if(!(Files.getAttribute(root,"unix:nlink") instanceof Integer))throw new UnsupportedOperationException();}
            catch(UnsupportedOperationException|IllegalArgumentException unavailable){
                calcite.test.StandaloneSkip.missing("unix:nlink physical identity");return;
            }
            if(args.length==1&&args[0].equals("mixed")){ String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");mixedOnline(fixture(root.resolve("mixed"),Path.of(a)),Path.of(a));mixedRefusal(fixture(root.resolve("mixed-refusal"),Path.of(a)),Path.of(a));return;}
            var a=healthy(fixture(root.resolve("scalar"),null),false,null);
            var b=healthy(fixture(root.resolve("group"),null),true,args.length==0?null:Path.of(args[0]));
            for(int i=0;i<a.cuts.size();i++)same(a.cuts.get(i),b.cuts.get(i),"exact healthy default vs selected pair "+i);
            nativeProof(b);
            capturedBeforeStage(fixture(root.resolve("capture-healthy"),null),false);
            capturedBeforeStage(fixture(root.resolve("capture-pending"),null),true);
            transientRetry(fixture(root.resolve("transient"),null));
            for(int omitted=0;omitted<3;omitted++){
                var old=healthyPair(fixture(root.resolve("scalar-pair-"+omitted),null,omitted),omitted,false,null);
                var pair=healthyPair(fixture(root.resolve("group-pair-"+omitted),null,omitted),omitted,true,
                        args.length==0?null:Path.of(args[0]).resolve("pair-"+omitted));
                for(int i=0;i<old.cuts.size();i++)same(old.cuts.get(i),pair.cuts.get(i),"pair scalar vs group "+omitted+" "+i);
                nativePairProof(omitted,pair);
            }
            pairRetry(fixture(root.resolve("pair-transient"),null,1));
            String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
            if(assets!=null){
                actualOnline(fixture(root.resolve("online"),Path.of(assets)),Path.of(assets));
                onlinePair(fixture(root.resolve("online-pair"),Path.of(assets),2),Path.of(assets));
                mixedOnline(fixture(root.resolve("mixed"),Path.of(assets)),Path.of(assets));
                mixedRefusal(fixture(root.resolve("mixed-refusal"),Path.of(assets)),Path.of(assets));
            }
            System.out.println("healthy ready cut journal forces "+a.forces+" -> "+b.forces+"; 6 exact typed physical rows");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
