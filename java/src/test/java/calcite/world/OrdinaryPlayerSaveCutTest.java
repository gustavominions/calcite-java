package calcite.world;

import calcite.data.ProgressJson;
import calcite.runtime.*;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.file.StandardOpenOption.*;

/** Physical internal writer fixture for one disposable local player.
 * The actual reserved lifecycle is separately exercised by
 * CompletePlayerCheckpointTest and PlayerDisconnectFamilyTest. */
public final class OrdinaryPlayerSaveCutTest {
    private static final UUID PLAYER=new UUID(506,777);
    private static final String DATA="players/data/"+PLAYER+".dat",OLD=DATA+"_old",
            STATS="players/stats/"+PLAYER+".json",ADV="players/advancements/"+PLAYER+".json";
    private static final List<String> KEYS=List.of(DATA,STATS,ADV);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    @FunctionalInterface interface Attempt {void run()throws IOException;}
    private static void refuses(Attempt action,String reason)throws IOException{
        try{action.run();throw new AssertionError("accepted "+reason);}
        catch(IOException expected){check(expected.getMessage().contains(reason),expected.toString());}
    }
    private static CompoundTag move(CompoundTag prior,double x){
        return PlayerSaveFiles.withPose(prior,"minecraft:overworld",new SavedPlayerPosition.Position(x,64,8.5),
                new SavedPlayerPosition.Rotation(90,0));
    }
    private static PlayerStatistics stats(int n){var s=new PlayerStatistics(false);s.awardCustom("jump",n);return s;}
    private static byte[] adv(int n)throws IOException{
        return ProgressJson.advancements(Map.of("minecraft:story/root",Map.of("criteria",
                Map.of("done","2026-12-23 11:00:0"+n+" +0000"),"done",true)),MinecraftProtocol.DATA_VERSION,1<<20);
    }
    private static Map<String,byte[]> physical(Path world)throws IOException{
        var o=new LinkedHashMap<String,byte[]>();for(var key:List.of(DATA,OLD,STATS,ADV))o.put(key,Files.readAllBytes(world.resolve(key)));return o;
    }
    private static Map<String,byte[]> rows(OrdinaryPlayerSaveCut cut){
        var out=new LinkedHashMap<String,byte[]>();for(var row:cut.records())out.put(row.key(),row.payload());return out;
    }
    private static List<RescueJournalFrames.Batch> batches(Path journal)throws IOException{
        var decoded=RescueJournalFrames.read(Files.readAllBytes(journal));
        check(decoded.problem()==null&&decoded.torn()==0,"bad actual player journal");
        return decoded.batches();
    }
    private static void exact(RescueJournalFrames.Batch batch,long tick,Map<String,byte[]> rows){
        check(batch.tick()==tick&&batch.records().size()==rows.size(),"actual family frame tick/size");
        int i=0;for(var entry:rows.entrySet()){
            var r=batch.records().get(i++);
            check(r.tick()==tick&&r.kind()==1&&r.key().equals(entry.getKey())&&Arrays.equals(entry.getValue(),r.payload()),"actual family record bytes/order "+entry.getKey());
        }
    }
    private static void unchanged(Path world,Map<String,byte[]> old)throws IOException{
        for(var e:old.entrySet())check(Arrays.equals(e.getValue(),Files.readAllBytes(world.resolve(e.getKey()))),"physical source changed "+e.getKey());
    }
    private static void run(Path root)throws Exception{
        var world=Files.createDirectory(root.resolve("world"));var logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var files=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        files.save(PLAYER,move(new CompoundTag(Map.of("FixtureExtra",new StringTag("kept"),"UUID",new IntArrayTag(new int[]{0,506,0,777}))),8.25));
        var prior=files.load(PLAYER).orElseThrow().data();
        files.save(PLAYER,move(prior,8.5));
        new PlayerStatisticsFiles(world).save(PLAYER,stats(3));
        new PlayerProgressFiles(world).saveAdvancementsSnapshot(PLAYER,adv(0),bytes->{});
        var old=physical(world);
        Path log=logs.resolve("journal-1.bin");var started=new AtomicInteger();
        byte[][] terminal=new byte[3][];
        try(var ch=FileChannel.open(world.resolve("session.lock"),CREATE,WRITE);var lock=ch.lock()){
            try(var journal=StockWorldRescue.open(world,logs,"world",16L<<20,lock)){
                var source=files.captureCheckpoint(PLAYER);var after=move(source.current().orElseThrow(),8.625);
                byte[] desired=adv(1);
                var stat=new PlayerStatisticsFiles(world).prepareSnapshot(PLAYER,stats(9).saveJson());
                var progress=new PlayerProgressFiles(world).prepareAdvancementsSnapshot(PLAYER,desired);
                byte[] prefix=Files.readAllBytes(log);
                journal.tick(29);
                var foreignStats=new PlayerStatisticsFiles(world).prepareSnapshot(new UUID(506,778),stats(4).saveJson());
                refuses(()->OrdinaryPlayerSaveCut.capture(world,PLAYER,files,source.source(),after,foreignStats,progress,29,journal,false),"another family");
                refuses(()->OrdinaryPlayerSaveCut.capture(world.resolve("other"),PLAYER,files,source.source(),after,null,null,29,journal,false),"another family");
                var cut=OrdinaryPlayerSaveCut.capture(world,PLAYER,files,source.source(),after,stat,progress,29,journal,false);
                var wrong=OrdinaryPlayerSaveCut.capture(world,PLAYER,files,source.source(),after,stat,progress,29,journal,false);
                var wanted=rows(cut);
                check(List.copyOf(wanted.keySet()).equals(KEYS),"ordinary family intent order");
                Arrays.fill(desired,(byte)0);Arrays.fill(cut.records().getFirst().payload(),(byte)0);
                unchanged(world,old);check(Arrays.equals(prefix,Files.readAllBytes(log)),"capture appended journal");
                journal.tick(31);
                var receipt=cut.publish(()->{
                    try{
                        unchanged(world,old);var frames=batches(log);
                        check(frames.size()==1,"durable family not before primary");exact(frames.getFirst(),29,wanted);
                    }catch(IOException e){throw new java.io.UncheckedIOException(e);}
                    started.incrementAndGet();
                });
                refuses(()->receipt.accept(wrong),"foreign");
                var next=receipt.accept(cut);
                refuses(()->receipt.accept(cut),"already accepted");
                refuses(()->cut.publish(()->{}),"already issued");
                files.verifyCheckpoint(next);unchanged(world,wanted);
                check(Arrays.equals(Files.readAllBytes(world.resolve(OLD)),old.get(DATA)),"physical previous primary changed");
                // A stale physical backup after capture refuses the *whole*
                // cut before the journal, even if the primary still decodes.
                var backupDrift=OrdinaryPlayerSaveCut.capture(world,PLAYER,files,next,after,null,null,32,journal,false);
                byte[] beforeBackup=Files.readAllBytes(world.resolve(OLD));Files.write(world.resolve(OLD),old.get(OLD));
                refuses(()->backupDrift.publish(started::incrementAndGet),"player files changed");
                check(batches(log).size()==1&&started.get()==1,"stale backup wrote a family");
                Files.write(world.resolve(OLD),beforeBackup);
                var stamp=FileTime.fromMillis(1_650_000_000_000L);
                Files.setLastModifiedTime(world.resolve(STATS),stamp);Files.setLastModifiedTime(world.resolve(ADV),stamp);
                var again=OrdinaryPlayerSaveCut.capture(world,PLAYER,files,next,after,
                        new PlayerStatisticsFiles(world).prepareSnapshot(PLAYER,stats(9).saveJson()),
                        new PlayerProgressFiles(world).prepareAdvancementsSnapshot(PLAYER,adv(1)),33,journal,false);
                var same=rows(again);check(List.copyOf(same.keySet()).equals(List.of(DATA)),"unchanged progress journaled");
                next=again.publish(started::incrementAndGet).accept(again);
                var frames=batches(log);check(frames.size()==2,"exact primary receipt inferred from CRC dedup");
                exact(frames.getLast(),33,same);
                check(Files.getLastModifiedTime(world.resolve(STATS)).equals(stamp)&&Files.getLastModifiedTime(world.resolve(ADV)).equals(stamp),"unchanged physical progress rewritten");
                // All three intents are durable before this later physical
                // failure. Drift the real statistics target after the exact
                // append so the primary pair moves but statistics CAS refuses.
                var bad=OrdinaryPlayerSaveCut.capture(world,PLAYER,files,next,move(after,8.875),
                        new PlayerStatisticsFiles(world).prepareSnapshot(PLAYER,stats(13).saveJson()),
                        new PlayerProgressFiles(world).prepareAdvancementsSnapshot(PLAYER,adv(2)),34,journal,false);
                var finalRows=rows(bad);var beforeFailure=physical(world);
                refuses(()->bad.publish(()->{
                    try{
                        exact(batches(log).getLast(),34,finalRows);
                        unchanged(world,beforeFailure);
                        Files.writeString(world.resolve(STATS),stats(15).saveJson());
                    }catch(IOException e){throw new java.io.UncheckedIOException(e);}
                    started.incrementAndGet();
                }),"progress file changed");
                check(started.get()==3&&batches(log).size()==3,"partial physical failure changed durable source");
                check(Arrays.equals(Files.readAllBytes(world.resolve(DATA)),finalRows.get(DATA))
                        &&Arrays.equals(Files.readAllBytes(world.resolve(OLD)),beforeFailure.get(DATA))
                        &&Arrays.equals(Files.readAllBytes(world.resolve(ADV)),beforeFailure.get(ADV)),"wrong physical failed-family prefix");
                var heldBaseline=next;refuses(()->files.verifyCheckpoint(heldBaseline),"player files changed"); // old baseline never acknowledged
                int i=0;for(var key:KEYS)terminal[i++]=finalRows.get(key);
            }
            // Observed older physical files (and prior exact backup) are
            // restored independently of the already durable complete journal.
            for(var e:old.entrySet())Files.write(world.resolve(e.getKey()),e.getValue());
            try(var reopened=StockWorldRescue.open(world,logs,"world",16L<<20,lock)){
                for(int i=0;i<KEYS.size();i++)check(Arrays.equals(terminal[i],Files.readAllBytes(world.resolve(KEYS.get(i)))),"cold physical family mismatch");
            }
        }
        System.out.println("ordinary complete player cut: exact 3/1/3 ordered families at captured 29/33/34, stale backup refusal, unchanged progress, partial physical progress failure without receipt, cold exact recovery");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("ordinary-player-cut");
        try{run(root);}finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
