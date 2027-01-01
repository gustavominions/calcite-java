package calcite.world;

import calcite.wire.PlayJoinPackets.Difficulty;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;

public final class StockMetadataPhaseHandoffTest {
    private static final String LEVEL="level.dat", OLD="level.dat_old",
            CLOCK="data/minecraft/world_clocks.dat", RULES="data/minecraft/game_rules.dat";
    private static final List<String> FILES=List.of(LEVEL,CLOCK,RULES);
    @FunctionalInterface private interface Checked {void run()throws Exception;}
    private static void refused(Checked call)throws Exception{
        try{call.run();throw new AssertionError("stage was accepted");}catch(IOException expected){}
    }
    private record Fixture(Path world,Path logs,Map<String,byte[]> before){}
    private static Fixture fixture(Path folder)throws Exception{
        var world=Files.createDirectory(folder.resolve("world"));
        var logs=Files.createDirectory(folder.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        var before=new LinkedHashMap<String,byte[]>();
        for(var key:FILES)before.put(key,Files.readAllBytes(world.resolve(key)));
        before.put(OLD,Files.exists(world.resolve(OLD))?Files.readAllBytes(world.resolve(OLD)):null);
        return new Fixture(world,logs,before);
    }
    private static Map<String,byte[]> journal(Fixture f,int batches,long tick)throws Exception{
        var read=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve("journal-1.bin")));
        assert read.problem()==null&&read.torn()==0&&read.batches().size()==batches;
        var batch=read.batches().getLast();
        assert batch.tick()==tick;
        var images=new LinkedHashMap<String,byte[]>();
        for(var row:batch.records()){
            assert row.tick()==tick;
            assert images.put(row.key(),row.payload())==null;
        }
        assert images.keySet().equals(new LinkedHashSet<>(FILES));
        return images;
    }
    private static void unchanged(Fixture f)throws Exception{
        for(var image:f.before.entrySet()){
            var path=f.world.resolve(image.getKey());
            assert Arrays.equals(image.getValue(),Files.exists(path)?Files.readAllBytes(path):null):image.getKey();
        }
    }
    private static void matches(Fixture f,Map<String,byte[]> images)throws Exception{
        for(var image:images.entrySet())assert Arrays.equals(image.getValue(),Files.readAllBytes(f.world.resolve(image.getKey()))):image.getKey();
    }
    private static void noTemporary(Fixture f)throws Exception{
        try(var paths=Files.walk(f.world)){assert paths.noneMatch(p->p.getFileName().toString().startsWith(".calcite-time-"));}
    }
    private static int rule(Fixture f)throws Exception{
        var data=(calcite.wire.NbtCodec.CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve(RULES))).tag();
        var rules=(calcite.wire.NbtCodec.CompoundTag)data.children().get("data");
        return ((calcite.wire.NbtCodec.IntTag)rules.children().get("minecraft:random_tick_speed")).value();
    }

    private static Map<String,byte[]> normal(Fixture f,boolean split)throws Exception{
        Map<String,byte[]> last;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
            var lane=Executors.newSingleThreadExecutor()){
            var clock=owner.prepareStockClockSave();
            var start=clock.start();
            var first=start.clocks().tick(true,true);
            long time=start.metadata().time()+1;
            var live=owner.stockGameRules();
            clock.bindRules(live);live.set("random_tick_speed",4);
            owner.rescueTick(71);
            if(split){
                var journalPath=f.logs.resolve("journal-1.bin");
                byte[] initialJournal=Files.exists(journalPath)?Files.readAllBytes(journalPath):null;
                var old=clock.captureCheckpoint(time,first,30_001,Difficulty.HARD,null,null);
                var bytes=old.exactImages();
                assert bytes.size()==4&&old.savedTick()==71;
                assert Arrays.equals(f.before.get(LEVEL),bytes.get(f.world.resolve(OLD)));
                byte[] saved=bytes.get(f.world.resolve(LEVEL)).clone();
                Arrays.fill(bytes.get(f.world.resolve(LEVEL)),(byte)0);
                assert Arrays.equals(old.exactImages().get(f.world.resolve(LEVEL)),saved);
                live.set("random_tick_speed",9);
                var younger=clock.captureCheckpoint(time+1,first.tick(true,true),30_002,Difficulty.NORMAL,null,null);
                unchanged(f);noTemporary(f);
                assert Arrays.equals(initialJournal,Files.exists(journalPath)?Files.readAllBytes(journalPath):null);
                try(var receipt=clock.stageCaptured(old)){
                    var held=journal(f,1,71);
                    for(var key:FILES)assert Arrays.equals(old.exactImages().get(f.world.resolve(key)),held.get(key)):key;
                    unchanged(f);
                    assert !owner.checkpointDrainedRescue();
                    refused(()->clock.stageCheckpoint(time+1,first.tick(true,true),30_002,Difficulty.NORMAL,null,null));
                    refused(()->clock.flush(time+1,first,30_002,Difficulty.NORMAL));
                    owner.rescueTick(91);
                    lane.submit(()->{receipt.publish();return null;}).get();
                    refused(receipt::publish);
                    matches(f,held);
                    assert rule(f)==4;
                    assert Arrays.equals(f.before.get(LEVEL),Files.readAllBytes(f.world.resolve(OLD)));
                }
                owner.rescueTick(71);
                refused(()->clock.stageCaptured(old));refused(()->clock.stageCaptured(younger));
                noTemporary(f);journal(f,1,71);
            }else{
                clock.checkpoint(time,first,30_001,Difficulty.HARD);
                live.set("random_tick_speed",9);
            }
            var firstLevel=Files.readAllBytes(f.world.resolve(LEVEL));
            owner.rescueTick(92);
            if(split){
                try(var receipt=clock.stageCheckpoint(time+1,first.tick(true,true),30_002,Difficulty.NORMAL,null,null)){
                    last=journal(f,2,92);
                    assert Arrays.equals(firstLevel,Files.readAllBytes(f.world.resolve(LEVEL)));
                    receipt.publish();
                }
            }else{
                clock.checkpoint(time+1,first.tick(true,true),30_002,Difficulty.NORMAL);
                last=journal(f,2,92);
            }
            matches(f,last);
            assert rule(f)==9;
            assert Arrays.equals(firstLevel,Files.readAllBytes(f.world.resolve(OLD)));
            last.put(OLD,Files.readAllBytes(f.world.resolve(OLD)));
            noTemporary(f);
        }
        // Replay the synced journal over the earlier physical primary images.
        for(var key:FILES)Files.write(f.world.resolve(key),f.before.get(key));
        try(var reopened=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            for(var key:FILES)assert Arrays.equals(last.get(key),Files.readAllBytes(f.world.resolve(key)));
        }
        return last;
    }

    private static void refusedPublication(Fixture f,boolean corruptStage)throws Exception{
        Map<String,byte[]> expected;
        var world=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            var clock=world.prepareStockClockSave();var live=world.stockGameRules();
            clock.bindRules(live);live.set("random_tick_speed",6);
            var start=clock.start();
            world.rescueTick(111);
            var receipt=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),
                    40_000,Difficulty.NORMAL,null,null);
            expected=journal(f,1,111);
            unchanged(f);
            if(corruptStage){
                // Damage a disposable staged image, not an actual player's disk.
                try(var files=Files.list(f.world)){
                    var tmp=files.filter(p->p.getFileName().toString().startsWith(".calcite-time-")).findFirst().orElseThrow();
                    Files.write(tmp,new byte[]{1,2,3});
                }
                refused(receipt::publish);
            }else refused(receipt::close);
            unchanged(f);noTemporary(f);
            refused(()->clock.checkpoint(start.metadata().time()+2,start.clocks(),40_001,null));
            refused(()->world.checkpointDrainedRescue());
        }finally{refused(world::close);}
        // The exact already-synced intended images remain in the journal even
        // after a refused target write or abandoned sealed receipt.
        try(var reopened=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            matches(f,expected);assert rule(f)==6;
        }
    }

    /** The held stock metadata receipt does not block journal/physical
     * publication of a different owned terrain record in the meantime. */
    private static void interleaved(Fixture f)throws Exception{
        var pos=new ChunkPos(0,0);
        var region=f.world.resolve("dimensions/minecraft/overworld/region");
        var physical=region.resolve(pos.regionFilename());
        byte[] original=Files.readAllBytes(physical),changed;
        Map<String,byte[]> metadata;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
            var lane=Executors.newSingleThreadExecutor()){
            var settings=(calcite.wire.NbtCodec.CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
            var disk=owner.openStockChunkStorage("minecraft:overworld",
                    (calcite.wire.NbtCodec.CompoundTag)settings.children().get("data"),
                    SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            var prior=disk.load(pos).orElseThrow().document();
            var fields=new LinkedHashMap<>(prior.tag().children());
            fields.put("LastUpdate",new calcite.wire.NbtCodec.LongTag(121));
            var next=prior.withTag(new calcite.wire.NbtCodec.CompoundTag(fields));changed=next.bytes();
            var clock=owner.prepareStockClockSave();var rules=owner.stockGameRules();clock.bindRules(rules);
            rules.set("random_tick_speed",7);var start=clock.start();
            owner.rescueTick(120);
            try(var receipt=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),
                    45_000,Difficulty.NORMAL,null,null)){
                metadata=journal(f,1,120);unchanged(f);
                owner.rescueTick(121);
                lane.submit(()->{disk.save(pos,prior,next,new java.util.concurrent.atomic.AtomicBoolean(true));return null;}).get();
                unchanged(f);
                var read=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve("journal-1.bin")));
                assert read.problem()==null&&read.batches().size()==2;
                var terrain=read.batches().getLast().records().getFirst();
                assert terrain.key().equals("dimensions/minecraft/overworld/region/c.0.0.chunk")&&terrain.tick()==121;
                assert !Arrays.equals(original,Files.readAllBytes(physical));
                lane.submit(()->{receipt.publish();return null;}).get();
                matches(f,metadata);
                try(var r=AnvilRegionFile.openReadOnly(region,0,0)){assert Arrays.equals(changed,r.read(pos).orElseThrow());}
            }
        }
        for(var key:FILES)Files.write(f.world.resolve(key),f.before.get(key));
        Files.write(physical,original);
        try(var reopened=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            matches(f,metadata);
            try(var r=AnvilRegionFile.openReadOnly(region,0,0)){assert Arrays.equals(changed,r.read(pos).orElseThrow());}
        }
    }

    private static void staleBeforeSeal(Fixture f)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var clock=owner.prepareStockClockSave();var start=clock.start();
            var rules=owner.stockGameRules();clock.bindRules(rules);rules.set("random_tick_speed",6);
            owner.rescueTick(81);
            var cut=clock.captureCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),
                    44_000,Difficulty.NORMAL,null,null);
            var journal=f.logs.resolve("journal-1.bin");
            byte[] before=Files.exists(journal)?Files.readAllBytes(journal):null;
            owner.rescueTick(82);refused(()->clock.stageCaptured(cut));owner.rescueTick(81);
            var path=f.world.resolve(RULES);
            var replacement=Files.createTempFile(path.getParent(),"foreign-rule-", ".dat");
            Files.write(replacement,Files.readAllBytes(path));
            Files.move(replacement,path,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            refused(()->clock.stageCaptured(cut));
            unchanged(f);noTemporary(f);
            assert Arrays.equals(before,Files.exists(journal)?Files.readAllBytes(journal):null);
        }
    }

    private static void unjournaled(Fixture f)throws Exception{
        try(var owner=SavedWorldStart.open(f.world)){
            var clock=owner.prepareStockClockSave();var start=clock.start();
            try(var receipt=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),50_000,
                    Difficulty.NORMAL,null,null)){unchanged(f);}
            unchanged(f);noTemporary(f);
            clock.checkpoint(start.metadata().time()+1,start.clocks().tick(true,true),50_000,Difficulty.NORMAL);
            assert !Arrays.equals(f.before.get(LEVEL),Files.readAllBytes(f.world.resolve(LEVEL)));
        }
    }

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-metadata-phases");
        try{
            var direct=normal(fixture(Files.createDirectory(scratch.resolve("direct"))),false);
            var split=normal(fixture(Files.createDirectory(scratch.resolve("split"))),true);
            assert direct.keySet().equals(split.keySet());
            for(var key:direct.keySet())assert Arrays.equals(direct.get(key),split.get(key)):key;
            refusedPublication(fixture(Files.createDirectory(scratch.resolve("damaged-stage"))),true);
            refusedPublication(fixture(Files.createDirectory(scratch.resolve("abandoned"))),false);
            interleaved(fixture(Files.createDirectory(scratch.resolve("interleaved"))));
            staleBeforeSeal(fixture(Files.createDirectory(scratch.resolve("stale-capture"))));
            System.out.println("metadata byte cut: no stage or journal; older level+backup+clock+rules exact, younger rules retained, stale tick/source/ordinal and duplicate refused");
            unjournaled(fixture(Files.createDirectory(scratch.resolve("no-journal"))));
            System.out.println("StockMetadataPhaseHandoffTest: held journal/target cut, interleaved terrain, captured rules, exact direct/worker bytes, refusals and physical recovery");
        }finally{
            try(var files=Files.walk(scratch)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
}
