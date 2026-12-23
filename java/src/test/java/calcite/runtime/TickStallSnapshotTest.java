package calcite.runtime;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class TickStallSnapshotTest {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-22T10:00:00Z"),ZoneOffset.UTC);
    private static final long SECOND=1_000_000_000L;

    public static void main(String[] args)throws Exception{
        Path scratch=Files.createTempDirectory("calcite-stall-snapshots");
        try{
            shape(Files.createDirectory(scratch.resolve("shape")));
            failed(Files.createDirectory(scratch.resolve("failed")));
            var asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            if(asset!=null)live(Files.createDirectory(scratch.resolve("live")),PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
            else System.out.println("native stock server integration skipped (registry snapshot unavailable)");
            System.out.println("TickStallSnapshotTest: real owner, 100 prior ticks, exact limits, async private files, retention and failure");
        }finally{
            try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static final class Work implements WholeRegions.Work<Object>{
        final AtomicLong time=new AtomicLong();
        final long[] phases=new long[5];
        boolean reject,fail;
        public boolean packets(Object live,long now){time.addAndGet(phases[0]);return !reject;}
        public void global(Object live,long now){time.addAndGet(phases[1]);}
        public void world(Object live,long now)throws IOException{time.addAndGet(phases[2]);if(fail)throw new IOException("fixture rejected tick");}
        public RegionScheduler.Placement barrier(Object live){time.addAndGet(phases[3]);return RegionScheduler.Placement.empty();}
        public void finish(Object live,long now){time.addAndGet(phases[4]);}
        void tick(WholeRegions<Object> owner,long start,long world,long barrier)throws Exception{
            Arrays.fill(phases,0);phases[2]=world;phases[3]=barrier;time.set(start);assert owner.tick(start);
        }
    }

    private static void shape(Path folder)throws Exception{
        var reported=new ArrayList<String>();
        try(var stalls=new TickStallSnapshots(folder,CLOCK,reported::add)){
            var work=new Work();
            var owner=new WholeRegions<>(new Object(),work,stalls,work.time::get);
            // Strict threshold; an almost-five-second tick leaves no file or writer.
            work.tick(owner,SECOND,TickStallSnapshots.STALL_NS-1,0);
            assert Files.notExists(folder.resolve("debug"));
            long start=10*SECOND;
            for(int i=1;i<=150;i++){
                work.tick(owner,start,i*1_000_000L,0);
                start+=200_000_000L;
            }
            start+=SECOND;
            work.tick(owner,start,6*SECOND,200_000_000);
            long firstOver=work.time.get();
            waitFor(stalls,reported,1);
            assert reported.getFirst().equals("One tick took 6.2 s. That tick and the ones before it are in debug/snapshots/stall-2026-12-22_10.00.00.txt");
            var directory=folder.resolve("debug/snapshots");
            var first=directory.resolve("stall-2026-12-22_10.00.00.txt");
            var text=Files.readString(first);
            assert text.contains("One tick took 6200.0 ms");
            assert text.contains("Tick 152: 6200.0 ms");
            assert text.contains("world: 6000.0\nbarrier: 200.0\n");
            assert text.contains("It started 1200.0 ms after the tick before it did.");
            assert text.contains("== The 100 ticks before it ==");
            var lines=text.stripTrailing().split("\n");
            assert lines[lines.length-100].strip().replaceAll("\\s+"," ").equals("-1 200.0 150.0 0.0 0.0 150.0 0.0 0.0 0.0");
            assert lines[lines.length-1].strip().replaceAll("\\s+"," ").equals("-100 - 51.0 0.0 0.0 51.0 0.0 0.0 0.0");
            assert !text.contains(folder.toString());
            if(Files.getFileStore(first).supportsFileAttributeView("posix"))
                assert Files.getPosixFilePermissions(first).equals(PosixFilePermissions.fromString("rw-------"));
            Files.writeString(directory.resolve("mine.txt"),"kept");
            Files.writeString(directory.resolve("stall-notes.md"),"kept");
            Files.createDirectory(directory.resolve("stall-directory.txt"));
            // Ends inside the 60-second cooldown even though it is itself long.
            work.tick(owner,firstOver+SECOND,7*SECOND,0);
            stalls.poll();assert reported.size()==1;
            assert names(directory).size()==1;
            // A tick ending at the exact gap is eligible, and the same wall-clock stamp is not overwritten.
            work.tick(owner,firstOver+TickStallSnapshots.GAP_NS-5*SECOND,5*SECOND,0);
            waitFor(stalls,reported,2);
            assert names(directory).size()==2;
            assert Files.readString(first).equals(text);
            for(int i=3;i<=9;i++){
                long end=work.time.get()+TickStallSnapshots.GAP_NS;
                work.tick(owner,end-5*SECOND,5*SECOND,0);
                waitFor(stalls,reported,i);
                String relative=reported.getLast().substring(reported.getLast().indexOf("debug/snapshots/"));
                assert Files.isRegularFile(folder.resolve(relative));
                assert names(directory).size()==Math.min(i,5);
            }
            assert Files.readString(directory.resolve("mine.txt")).equals("kept");
            assert Files.readString(directory.resolve("stall-notes.md")).equals("kept");
            assert Files.isDirectory(directory.resolve("stall-directory.txt"));
        }
    }

    private static void failed(Path folder)throws Exception{
        var notes=new ArrayList<String>();
        var blocked=folder.resolve("debug");
        Files.writeString(blocked,"untouched");
        try(var stalls=new TickStallSnapshots(folder,CLOCK,notes::add)){
            var work=new Work();
            var owner=new WholeRegions<>(new Object(),work,stalls,work.time::get);
            work.tick(owner,SECOND,5*SECOND,0);waitFor(stalls,notes,1);
            assert notes.getFirst().contains("couldn't be saved");
            assert Files.readString(blocked).equals("untouched");
        }
        Files.delete(blocked);
        try(var stalls=new TickStallSnapshots(folder,CLOCK,notes::add)){
            var work=new Work();work.phases[0]=6*SECOND;work.reject=true;
            var owner=new WholeRegions<>(new Object(),work,stalls,work.time::get);
            assert !owner.tick(SECOND);
            assert Files.notExists(blocked);
            work.reject=false;work.fail=true;
            try{owner.tick(work.time.get());throw new AssertionError("failed world tick accepted");}
            catch(IOException expected){}
            assert Files.notExists(blocked);
        }
    }

    private static void live(Path server,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var world=Files.createDirectory(server.resolve("world"));
        SavedWorldStartTest.setUp(world);
        var policy=new PreparedCohortService.Policy("fixture",new UUID(506,20),32,true,new TickRate(),()->1L,
                2,10,Duration.ofSeconds(5),null,server);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,1000,2)){
            var observer=new PreparedCohortService.AfterTick(){
                public void beforeTick(long tick){
                    if(tick==1)try{Thread.sleep(5_080);}catch(InterruptedException failure){Thread.currentThread().interrupt();throw new AssertionError(failure);}
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return tick<3;}
            };
            var done=PreparedCohortService.run(listener,world,registry,(name,digest,address)->Optional.empty(),policy,
                    (ack,placed)->{throw new AssertionError("unexpected client");},observer);
            assert done.ticks()==3;
        }
        var directory=server.resolve("debug/snapshots");
        var entries=names(directory);assert entries.size()==1;
        var text=Files.readString(directory.resolve(entries.getFirst()));
        assert text.contains("Tick 1: ")&&text.contains("One tick took 5")&&text.contains("packets: 5");
        assert !text.contains(server.toString());
        assert !Files.exists(world.resolve("debug"));
    }

    private static List<String> names(Path directory)throws Exception{
        try(var files=Files.list(directory)){
            return files.filter(Files::isRegularFile).map(p->p.getFileName().toString())
                    .filter(n->n.startsWith("stall-")&&n.endsWith(".txt")).sorted().toList();
        }
    }

    private static void waitFor(TickStallSnapshots stalls,List<String> reported,int count)throws Exception{
        long deadline=System.nanoTime()+10*SECOND;
        while(reported.size()<count){
            stalls.poll();if(System.nanoTime()>deadline)throw new AssertionError("writer did not settle");
            Thread.sleep(5);
        }
        assert reported.size()==count;
    }
}
