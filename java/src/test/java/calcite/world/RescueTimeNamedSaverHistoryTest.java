package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

/** A native CAL-3121 time-named successor retires obsolete saver hashes,
 * but its actual preceding level record remains an exact known source. */
public final class RescueTimeNamedSaverHistoryTest {
    private static final String COMMAND="data/fixture/command_storage.dat";
    private static final long NAMED_MS=123456;
    private record Source(Path world,List<byte[]> levels,List<byte[]> command){}
    private record History(Map<String,byte[]> journals,int latest,boolean prior){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static byte[] read(Path path)throws IOException{return Files.readAllBytes(path);}
    private static void same(byte[] a,Path target,String why)throws IOException{check(Arrays.equals(a,read(target)),why+" "+target);}
    private static Source source(Path root,Path output)throws Exception{
        Path world=Files.createDirectory(root.resolve("source"));
        SavedWorldStartTest.setUp(world);
        var levels=new ArrayList<byte[]>();var commands=new ArrayList<byte[]>();
        levels.add(read(world.resolve("level.dat")));
        try(var owner=SavedWorldStart.open(world)){
            var clock=owner.prepareStockClockSave();var start=clock.start();
            for(int i=1;i<=3;i++){
                clock.checkpoint(start.metadata().time()+i,start.clocks(),20000+i,null);
                levels.add(read(world.resolve("level.dat")));
            }
            var storage=owner.stockCommandStorage(world);
            for(int i=0;i<3;i++){
                storage.write("fixture","counter",new CompoundTag(Map.of("value",new IntTag(i))));
                commands.add(read(world.resolve(COMMAND)));
            }
        }
        if(output!=null){
            Files.createDirectories(output);
            for(int i=0;i<4;i++)Files.write(output.resolve("level-"+i+".dat"),levels.get(i));
            for(int i=0;i<3;i++)Files.write(output.resolve("command-"+i+".dat"),commands.get(i));
        }
        return new Source(world,List.copyOf(levels),List.copyOf(commands));
    }
    private static Map<String,History> histories(Source s)throws Exception{
        var logs=new LinkedHashMap<String,LinkedHashMap<String,byte[]>>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(RescueTimeNamedSaverHistoryTest.class.getResourceAsStream(
                "/calcite/runtime/rescue-time-named-saver-history.tsv"))))){
            for(String line;(line=in.readLine())!=null;){
                var fields=line.split("\t");check(fields.length==3,"native journal fixture width");
                logs.computeIfAbsent(fields[0],ignored->new LinkedHashMap<>()).put(fields[1],HexFormat.of().parseHex(fields[2]));
            }
        }
        var result=new LinkedHashMap<String,History>();
        for(var group:logs.entrySet()){
            boolean prior=!group.getKey().equals("no-prior"),later=group.getKey().equals("with-level");
            var ordered=group.getValue().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();
            check(ordered.size()==2,"real native saver history width");
            var first=RescueJournalFrames.read(ordered.getFirst().getValue());
            var next=RescueJournalFrames.read(ordered.getLast().getValue());
            check(first.problem()==null&&next.problem()==null&&first.torn()==0&&next.torn()==0&&
                    first.header().levelHash().equals(SavedWorldWritePlan.digest(s.levels.getFirst())),"actual original native hash");
            check(next.header().levelHash().isEmpty()&&next.header().levelTime().equals(NAMED_MS+" "+s.levels.get(2).length),"actual native time-named successor");
            var encoded=RescueJournalWriter.start(next.header());
            check(Arrays.equals(encoded,RescueJournalFrames.fileStart(next.header()))&&Arrays.equals(encoded,Arrays.copyOf(ordered.getLast().getValue(),encoded.length)),"time-name codec preserves native actual header");
            var records=first.batches().getFirst().records();
            if(prior)check(records.getFirst().key().equals("level.dat")&&Arrays.equals(records.getFirst().payload(),s.levels.get(1)),"actual preceding level body");
            check(Arrays.equals(records.getLast().payload(),s.command.get(1)),"native earlier command body");
            records=next.batches().getFirst().records();
            if(later)check(records.getFirst().key().equals("level.dat")&&Arrays.equals(records.getFirst().payload(),s.levels.get(3)),"actual later level body");
            check(Arrays.equals(records.getLast().payload(),s.command.get(2)),"native later command body");
            result.put(group.getKey(),new History(Map.copyOf(group.getValue()),later?3:1,prior));
        }
        check(result.keySet().equals(Set.of("with-level","without-level","no-prior")),"native history fixture missing");
        return result;
    }
    /** Only a genuinely unnamed merge carries the earlier exact saver
     * names across its boundary; a time-named one is not such a merge. */
    private static void unnamedControl(Source source,History history)throws Exception{
        var names=history.journals.keySet().stream().sorted().toList();
        var old=history.journals.get(names.getFirst());var next=RescueJournalFrames.read(history.journals.get(names.getLast()));
        var h=next.header();var stable=new RescueJournalFrames.Header(h.level(),h.dataVersion(),h.id(),"",h.startedMs());
        var bytes=new ByteArrayOutputStream();bytes.writeBytes(RescueJournalFrames.fileStart(stable));
        for(var batch:next.batches())bytes.writeBytes(RescueJournalFrames.frame(batch));
        check(RescueJournalPlan.plan("world",source.levels.getFirst(),Map.of(names.getFirst(),old,names.getLast(),bytes.toByteArray())).batches()==2,
                "genuine unnamed merge lost prior exact saver identity");
    }
    private record Cut(Path world,Path logs,byte[] primary,byte[] backup,byte[] terrain,Object backupKey,FileTime backupTime){}
    private static Cut cut(Path root,Source source,History history,int level,String shape)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        try(var files=Files.walk(source.world)){for(var path:files.sorted().toList()){
            Path dst=world.resolve(source.world.relativize(path));
            if(Files.isDirectory(path))Files.createDirectories(dst);else Files.copy(path,dst,StandardCopyOption.COPY_ATTRIBUTES);
        }}
        for(var entry:history.journals.entrySet())Files.write(logs.resolve(entry.getKey()),entry.getValue());
        Files.write(world.resolve(COMMAND),source.command.getFirst());
        Path current=world.resolve("level.dat"),backup=world.resolve("level.dat_old");
        byte[] primary=shape.equals("backup")?null:shape.equals("damaged")?Arrays.copyOf(source.levels.get(3),12):source.levels.get(level);
        byte[] previous=shape.equals("current")?source.levels.getFirst():source.levels.get(level);
        if(primary==null)Files.delete(current);else Files.write(current,primary);
        Files.write(backup,previous);Files.setLastModifiedTime(backup,FileTime.fromMillis(level==2?NAMED_MS:1000));
        if(primary!=null)Files.setLastModifiedTime(current,FileTime.fromMillis(level==2?NAMED_MS:1000));
        var attr=Files.readAttributes(backup,BasicFileAttributes.class);
        return new Cut(world,logs,primary,previous,read(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")),attr.fileKey(),attr.lastModifiedTime());
    }
    private static void verify(Cut cut,Source s,History history,boolean cold)throws Exception{
        same(s.levels.get(history.latest),cut.world.resolve("level.dat"),"exact restored latest level");
        same(s.command.get(2),cut.world.resolve(COMMAND),"exact latest ancillary source");
        same(cut.backup,cut.world.resolve("level.dat_old"),"untouched valid previous file");
        var attr=Files.readAttributes(cut.world.resolve("level.dat_old"),BasicFileAttributes.class);
        check(Objects.equals(attr.fileKey(),cut.backupKey)&&attr.lastModifiedTime().equals(cut.backupTime),"backup inode/mtime changed");
        same(cut.terrain,cut.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"),"unrelated physical terrain changed");
        if(cold)try(var saved=SavedWorldStart.open(cut.world)){
            check(saved.metadata().time()==12345+history.latest&&saved.commandSeed()==42,"actual cold metadata/generator differs");
        }
    }
    private static void accept(Cut cut,Source s,History history,boolean privateCopy)throws Exception{
        var preview=OfflineWorldRecovery.preview(cut.world,cut.logs,"world");
        check(preview.files()>=1,"known native exact pending source preview");
        if(privateCopy){
            var copied=cut.world.resolveSibling("copy");
            OfflineWorldRecovery.recover(cut.world,cut.logs,copied,"world",150);
            same(s.levels.get(history.latest),copied.resolve("level.dat"),"private exact restored level");
            same(s.command.get(2),copied.resolve(COMMAND),"private exact command");
            if(cut.primary==null)check(Files.notExists(cut.world.resolve("level.dat")),"private recovery changed source");
            else same(cut.primary,cut.world.resolve("level.dat"),"private source primary");
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(cut.world,cut.logs,"world",16L<<20)){}
        verify(cut,s,history,true);
        try(var entries=Files.list(cut.logs)){
            var applied=entries.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
            for(var journal:history.journals.entrySet())same(journal.getValue(),applied.resolve(journal.getKey()),"exact retained native journal");
            if(cut.primary!=null&&cut.primary.length==12)same(cut.primary,applied.resolve("replaced/level.dat"),"damaged primary before-image");
        }
    }
    private static void refuse(Cut cut,Source s,History history)throws Exception{
        try{OfflineWorldRecovery.preview(cut.world,cut.logs,"world");throw new AssertionError("obsolete/time-only source accepted by preview");}
        catch(IOException expected){check(expected.getMessage().contains("not one the journal saw"),expected.toString());}
        try(var owner=SavedWorldStart.openWithRescueJournal(cut.world,cut.logs,"world",16L<<20)){
            throw new AssertionError("unproven native time-only identity accepted at startup");
        }catch(IOException expected){check(expected.getMessage().contains("not one the journal saw"),expected.toString());}
        if(cut.primary==null)check(Files.notExists(cut.world.resolve("level.dat")),"refused absence changed");
        else same(cut.primary,cut.world.resolve("level.dat"),"refused old primary changed");
        same(cut.backup,cut.world.resolve("level.dat_old"),"refused previous changed");
        same(s.command.getFirst(),cut.world.resolve(COMMAND),"refused other data changed");
        for(var journal:history.journals.entrySet())same(journal.getValue(),cut.logs.resolve(journal.getKey()),"refused native journal changed");
    }
    /** Real halted recovery between physical replacement of the level and
     * the following independent saved-data file. Resume the existing mark,
     * preserving the old backup and exact archived primary. */
    private static void markCut(Cut cut,Source s,History history)throws Exception{
        Process child=new ProcessBuilder(System.getProperty("java.home")+"/bin/java","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimeNamedSaverHistoryTest.class.getName(),"--halt",cut.world.toString(),cut.logs.toString()).inheritIO().start();
        check(child.waitFor(25,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==90,"actual halted marked cut");
        same(s.levels.get(history.latest),cut.world.resolve("level.dat"),"earlier level write survived halt");
        same(s.command.getFirst(),cut.world.resolve(COMMAND),"later saved data not yet written");
        try(var owner=SavedWorldStart.openWithRescueJournal(cut.world,cut.logs,"world",16L<<20)){}
        verify(cut,s,history,true);
    }
    private static void halt(Path world,Path logs)throws Exception{
        var journal=new LinkedHashMap<String,byte[]>();
        try(var files=Files.list(logs)){for(var path:files.sorted().toList())journal.put(path.getFileName().toString(),read(path));}
        try(var channel=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=channel.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",lease,journal);check(active!=null,"actual recovery mark absent");
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            StockRescueReplay.applyOwned(world,lease,"world",journal,150,path->{
                if(path.equals(world.resolve(COMMAND)))Runtime.getRuntime().halt(90);
                try{keep.invoke(null,world,active.resolve("replaced"),path);}
                catch(ReflectiveOperationException failure){throw new IOException(failure);}
            });
            throw new AssertionError("halt did not reach later saved-data write");
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3&&args[0].equals("--halt")){halt(Path.of(args[1]),Path.of(args[2]));return;}
        Path root=Files.createTempDirectory("time-named-history");
        try{
            Source source=source(root,args.length==2&&args[0].equals("--export")?Path.of(args[1]):null);
            if(args.length!=0)return;
            var histories=histories(source);
            unnamedControl(source,histories.get("with-level"));
            int accepted=0,refused=0;
            for(var entry:histories.entrySet()){
                var mode=entry.getKey();var history=entry.getValue();
                for(String shape:List.of("current","backup","damaged")){
                    refuse(cut(root.resolve(mode+"-obsolete-"+shape),source,history,0,shape),source,history);refused++;
                    refuse(cut(root.resolve(mode+"-time-only-"+shape),source,history,2,shape),source,history);refused++;
                    if(history.prior){accept(cut(root.resolve(mode+"-prior-"+shape),source,history,1,shape),source,history,shape.equals("backup"));accepted++;}
                }
                if(history.latest==3){
                    for(String shape:List.of("current","backup","damaged")){
                        accept(cut(root.resolve(mode+"-latest-"+shape),source,history,3,shape),source,history,false);accepted++;
                    }
                    markCut(cut(root.resolve(mode+"-halted"),source,history,1,"damaged"),source,history);
                }
            }
            System.out.println("native time-named histories: "+accepted+" exact known current/previous/damaged cold recoveries, "+refused+" obsolete/time-only refusals, one actual halted marked continuation");
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
