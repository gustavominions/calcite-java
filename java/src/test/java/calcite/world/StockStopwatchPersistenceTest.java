package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class StockStopwatchPersistenceTest {
    private static final String KEY="data/minecraft/stopwatches.dat";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);

    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("calcite-stopwatch-persistence");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var path=root.resolve(KEY);
            assert Files.notExists(path);
            try(var save=SavedWorldStart.open(root);
                var owner=open(save,assets,registry,new TickRate(),new LiveBlockPublications())){
                owner.handedMillis(1000);
            }
            assert body(path).children().get("stopwatches").equals(new CompoundTag(Map.of())):
                    "fresh stock owner did not save empty native stopwatches";
            Files.setLastModifiedTime(path,STAMP);
            try(var save=SavedWorldStart.open(root);
                var owner=open(save,assets,registry,new TickRate(),new LiveBlockPublications())){
                owner.handedMillis(2000);
            }
            assert Files.getLastModifiedTime(path).equals(STAMP):"loaded empty stopwatches were rewritten";

            write(path,1000,2400);
            var logs=Files.createDirectory(temp.resolve("rescue"));
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=open(save,assets,registry,new TickRate(),new LiveBlockPublications())){
                owner.handedMillis(10_000);
                tick(owner,10_250);save.rescueTick(71);
                owner.bringAutosaveForward(1);assert owner.completedTick(6000);
                elapsed(path,1250,2650);
                var first=records(logs);assert first.size()==1;
                assert first.getFirst().tick()==71&&Arrays.equals(first.getFirst().payload(),Files.readAllBytes(path));
                Files.setLastModifiedTime(path,STAMP);
                owner.bringAutosaveForward(1);assert owner.completedTick(6000);
                assert Files.getLastModifiedTime(path).equals(STAMP)&&records(logs).size()==1;
                owner.handedMillis(10_900);save.rescueTick(72);
            }
            elapsed(path,1900,3300);
            var afterBytes=Files.readAllBytes(path);
            var later=records(logs);assert later.size()==2;
            assert later.getLast().tick()==72&&Arrays.equals(later.getLast().payload(),afterBytes);
            Files.delete(path);
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(afterBytes,Files.readAllBytes(path));
                try(var owner=open(save,assets,registry,new TickRate(),new LiveBlockPublications())){
                    // New process clock origin; the stopped interval is not elapsed time.
                    owner.handedMillis(90_000);owner.handedMillis(90_100);
                }
            }
            elapsed(path,2000,3400);
            replay(temp,root,path,assets,registry);
            System.out.println("StockStopwatchPersistenceTest: actual fresh/empty stock close, running monotonic autosave and final journal, exact cold restore/no stopped time, full replay driver recorded handoff");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static PreparedCohortService.TicketedWorld open(SavedWorldStart save,Path assets,
            PinnedVanillaRegistrySnapshot registry,TickRate rate,LiveBlockPublications out)throws IOException{
        var owner=LocatorStockWorldFixture.factory(assets,registry,out,rate).open(save);
        try{
            var commands=new StockFunctionCommands();
            owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                    (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
            return owner;
        }catch(RuntimeException failure){
            try{owner.close();}catch(IOException close){failure.addSuppressed(close);}throw failure;
        }
    }
    private static void tick(PreparedCohortService.TicketedWorld owner,long now)throws IOException{
        owner.handedMillis(now);owner.settleBeforeGlobalPhase();owner.tick();
    }
    private static void replay(Path temp,Path root,Path path,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var log=temp.resolve("replay.bin");var snapshot=ReplayWorldSnapshot.beside(log);
        ReplayWorldSnapshot.capture(root,snapshot);
        try(var tape=ReplayInputTape.record(log)){tape.tick(1000);tape.tick(1300);tape.tick(1900);}
        var reference=Files.readAllBytes(path);
        var dest=temp.resolve("replayed");
        var report=ReplayDriver.run(log,dest,registry,(privateWorld,tape)->new ReplayDriver.Environment(){
            final TickRate rate=new TickRate();final LiveBlockPublications out=new LiveBlockPublications();
            public PreparedCohortService.TicketedWorld openWorld(SavedWorldStart save)throws IOException{
                return open(save,assets,registry,rate,out);
            }
            public PreparedWorldPlay.JoinPackets presentation(PinnedVanillaRegistrySnapshot registry,
                    PreparedCohortService.TicketedWorld owner){return null;}
            public Optional<TickRate> rate(){return Optional.of(rate);}
            public Optional<LiveBlockPublications> publications(){return Optional.of(out);}
        });
        assert report.ticks()==3&&report.differences()==0;
        elapsed(dest.resolve(KEY),2900,4300);
        assert Arrays.equals(reference,Files.readAllBytes(path));
        assert Arrays.equals(reference,Files.readAllBytes(snapshot.resolve(KEY)));
    }
    private static void write(Path path,long first,long second)throws IOException{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("stopwatches",new CompoundTag(Map.of("race",new LongTag(first),"fixture:lap",new LongTag(second))));
        fields.put("fixture_payload",new StringTag("keep"));
        var envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",new CompoundTag(fields),"fixture_root",new StringTag("outer")));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(path))){
            gzip.write(NbtCodec.writeNamed(new Named("fixture",envelope)));
        }
    }
    private static CompoundTag body(Path path)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag()).children().get("data");
    }
    private static void elapsed(Path path,long first,long second)throws IOException{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(path));
        var root=(CompoundTag)doc.tag();var data=(CompoundTag)root.children().get("data");
        assert doc.name().equals("fixture")&&root.children().get("fixture_root").equals(new StringTag("outer"));
        assert data.children().get("fixture_payload").equals(new StringTag("keep"));
        assert data.children().get("stopwatches").equals(new CompoundTag(Map.of("minecraft:race",new LongTag(first),
                "fixture:lap",new LongTag(second)))):data;
    }
    private static List<RescueJournalFrames.Record> records(Path logs)throws IOException{
        var report=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert report.problem()==null&&report.torn()==0;
        return report.batches().stream().flatMap(batch->batch.records().stream()).filter(row->row.key().equals(KEY)).toList();
    }
}
