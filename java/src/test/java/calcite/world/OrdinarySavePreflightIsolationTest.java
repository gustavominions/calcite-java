package calcite.world;

import calcite.data.ProgressJson;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Ordinary owner host-preflight isolation; no provider session or network is involved. */
public final class OrdinarySavePreflightIsolationTest {
    private static final UUID A=new UUID(506,184401),B=new UUID(506,184402);
    private static final LoginConfigurationSession.Result ALPHA=verified(A,"RejectedSave"),
            BETA=verified(B,"HealthySave");
    private static final ChunkPos AT=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(1,0);
    private static final String DIM="minecraft:overworld",REGION="dimensions/minecraft/overworld/region",
            TERRAIN=REGION+"/c.0.0.chunk",LEVEL="level.dat",CLOCK="data/minecraft/world_clocks.dat",LOG="journal-1.bin";
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();

    public static void main(String[] args)throws Exception {
        if(args.length==2&&args[0].startsWith("--local-")){
            var world=Path.of(args[1]);
            if(args[0].equals("--local-seed")){localSeed(world);return;}
            localFailedTerrainDrain(world,args[0]);return;
        }
        Path root=Files.createTempDirectory("ordinary-save-isolation-");
        try{exercise(root);failedTerrainDrain(Files.createDirectory(root.resolve("failed-terrain")));}
        finally{try(var paths=Files.walk(root)){
            for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }}
        System.out.println("OrdinarySavePreflightIsolationTest: rejected terrain preflight, per-player refusal, healthy peer/world/terrain save and exact cold recovery");
    }

    /** Actual ordinary region has a durable journal, but its original file
     * descriptor fails its force. Only already enqueued independent player
     * families can persist, not a newly captured generation or world action. */
    private static void failedTerrainDrain(Path root)throws Exception{
        UUID lateId=new UUID(506,184403);
        var late=verified(lateId,"LateSave");
        Path world=Files.createDirectory(root.resolve("world")),rescue=Files.createDirectory(root.resolve("journal"));
        SavedWorldStartTest.setUp(world);setupPlayer(world,A,8.5);setupPlayer(world,B,8.75);setupPlayer(world,lateId,9);
        var before=new LinkedHashMap<String,byte[]>();
        for(var id:List.of(A,B,lateId))for(var key:List.of(nbt(id),stats(id),adv(id)))before.put(key,Files.readAllBytes(world.resolve(key)));
        Path mca=world.resolve(REGION).resolve(AT.regionFilename()),held=root.resolve("failed-region.mca");
        byte[] originalRegion=Files.readAllBytes(mca);
        var expected=new LinkedHashMap<ChunkPos,byte[]>();var accepted=new LinkedHashMap<String,byte[]>();
        var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20);
        try(var storage=Executors.newSingleThreadExecutor();
            var alpha=owner.reservePlayer(ALPHA);var beta=owner.reservePlayer(BETA);var third=owner.reservePlayer(late)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"failed region did not enable actual journaled descriptor");
            owner.observeOrdinaryRegionFence((phase,file)->{
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN){
                    check(file.late(),"failed ordinary descriptor not late");
                    try{
                        var field=AnvilRegionFile.class.getDeclaredField("file");field.setAccessible(true);
                        ((java.nio.channels.FileChannel)field.get(file)).close(); // next production force must fail
                    }catch(ReflectiveOperationException failed){throw new AssertionError(failed);}
                    Files.move(mca,held); // physical region unavailable while independent files drain
                }
            });
            var ap=storage.submit(alpha::prepare).get();var bp=storage.submit(beta::prepare).get();var cp=storage.submit(third::prepare).get();
            var a=joined(ap,ALPHA,481);var b=joined(bp,BETA,482);var c=joined(cp,late,483);
            var aa=ap.realmAnchor(ALPHA,a);var ba=bp.realmAnchor(BETA,b);var ca=cp.realmAnchor(late,c);
            var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
            var disk=owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
            var requests=new ArrayList<TicketedStockChunks.Storage.SaveRequest>();
            for(var at:List.of(AT,NEIGHBOR)){
                var old=disk.load(at).orElseThrow().document();var fields=new LinkedHashMap<>(old.tag().children());
                fields.put("LastUpdate",new LongTag(12013));fields.put("InhabitedTime",new LongTag(14000));
                var updated=old.withTag(new CompoundTag(fields));expected.put(at,updated.bytes());
                requests.add(new TicketedStockChunks.Storage.SaveRequest(at,old,updated,new AtomicBoolean(true)));
            }
            var gate=new java.util.concurrent.CountDownLatch(1);
            storage.submit(()->{gate.await();return null;});
            Path bad=world.resolve(stats(A));
            try{
                owner.rescueTick(12011);
                var snapshot=alpha.checkpointLiveStockSnapshot(ALPHA,close(a,aa,8.625),new PlayerInventory<>(),0,
                        new StockPlayVitals(a.savedData()),null,null,statistics(4).saveJson(),
                        advancement("2026-12-23 11:00:01 +0000"));
                var failedAlpha=alpha.queueCheckpoint(snapshot,storage);
                Files.delete(bad);Files.createDirectory(bad);
                owner.rescueTick(12012);
                beta.drainedLiveStock(BETA,close(b,ba,8.875),new PlayerInventory<>(),null,0,new StockPlayVitals(b.savedData()));
                beta.stageStatistics(BETA,statistics(9).saveJson());
                beta.stageAdvancements(BETA,advancement("2026-12-23 11:00:02 +0000"));
                var healthy=beta.queueOrdinaryDeparture(storage).orElseThrow();
                owner.rescueTick(12013);
                try{disk.beginOrdinaryRegion(requests).orElseThrow().await();throw new AssertionError("failed descriptor accepted");}
                catch(SavedWorldStart.SaveWriteUncertain e){check(e.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN,"wrong world fence");}
                check(!Files.exists(mca)&&Files.exists(held)&&read(rescue).batches().size()==1,"physical terrain/journal failure cut differs");
                // Neither late captured player family nor fresh admission can
                // use the older accepted drain authority.
                third.drainedLiveStock(late,close(c,ca,9.125),new PlayerInventory<>(),null,0,new StockPlayVitals(c.savedData()));
                third.stageStatistics(late,statistics(11).saveJson());
                third.stageAdvancements(late,advancement("2026-12-23 11:00:03 +0000"));
                var lateWrite=third.queueOrdinaryDeparture(storage).orElseThrow();
                gate.countDown();
                refuses(failedAlpha::get,null);
                check(healthy.get(),"previously queued healthy player did not drain");
                refuses(lateWrite::get,"fenced");
                for(var key:List.of(nbt(B),stats(B),adv(B))){
                    var got=Files.readAllBytes(world.resolve(key));check(!Arrays.equals(before.get(key),got),"healthy player file unchanged");
                    accepted.put(key,got);
                }
                check(!Files.exists(mca),"independent save touched failed region");
                try{owner.reservePlayer(BETA).close();throw new AssertionError("world admitted new session after terrain failure");}
                catch(IOException fenced){check(fenced.getMessage().contains("fenced"),"wrong world refusal");}
                try{owner.checkpointDrainedRescue();throw new AssertionError("uncertain world journal retired");}
                catch(IOException fenced){}
                var batches=read(rescue).batches();check(batches.size()==2,"unexpected journal groups");
                check(batches.get(1).records().stream().map(RescueJournalFrames.Record::key).toList()
                        .equals(List.of(nbt(B),stats(B),adv(B))),"unexpected independent journal family");
                for(var row:batches.get(1).records())check(Arrays.equals(row.payload(),accepted.get(row.key())),"physical player file differs");
            }finally{
                gate.countDown();
                if(Files.isDirectory(bad)){Files.delete(bad);Files.write(bad,before.get(stats(A)));}
            }
        }finally{
            try{owner.close();throw new AssertionError("uncertain world closed healthy");}catch(IOException expectedClose){}
            if(Files.exists(held)){Files.move(held,mca);Files.write(mca,originalRegion);}
        }
        for(var id:List.of(A,lateId))for(var key:List.of(nbt(id),stats(id),adv(id)))
            check(Arrays.equals(before.get(key),Files.readAllBytes(world.resolve(key))),"ineligible player changed");
        byte[] journal=Files.readAllBytes(rescue.resolve(LOG));
        // Both a failed terrain body and the earlier player family can be
        // reissued by actual cold recovery, never by the fenced live owner.
        for(var key:accepted.keySet())Files.write(world.resolve(key),before.get(key));
        try(var reopened=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            for(var row:expected.entrySet())check(Arrays.equals(row.getValue(),record(world,row.getKey())),"cold failed-region recovery differs");
            for(var row:accepted.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(world.resolve(row.getKey()))),"cold queued player differs");
            try(var next=reopened.reservePlayer(BETA)){}
        }
        try(var files=Files.list(rescue)){
            var archive=files.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
            check(Arrays.equals(journal,Files.readAllBytes(archive.resolve(LOG))),"cold journal archive differs");
        }
        System.out.println("ordinary failed terrain descriptor: prequeued healthy player drains, late/invalid player refused, exact cold recovery");
    }

    /** Linux kernel file-size cap: the source MCA is completely full up to
     * its existing end, and the actual new copy-on-write body cannot be
     * appended. Use only fresh disposable worlds, no injected writer. */
    private static void localSeed(Path world)throws Exception{
        Files.createDirectory(world);SavedWorldStartTest.setUp(world);
        setupPlayer(world,A,8.5);setupPlayer(world,B,8.75);setupPlayer(world,new UUID(506,184403),9);
        System.out.println(Files.size(world.resolve(REGION).resolve(AT.regionFilename())));
    }
    private static void localFailedTerrainDrain(Path world,String mode)throws Exception{
        boolean single=mode.equals("--local-single"),changed=mode.equals("--local-changed");
        check(single||changed||mode.equals("--local-group"),"unknown local fault mode");
        UUID lateId=new UUID(506,184403);var late=verified(lateId,"LateSave");
        var before=new LinkedHashMap<String,byte[]>();
        for(var id:List.of(A,B,lateId))for(var key:List.of(nbt(id),stats(id),adv(id)))before.put(key,Files.readAllBytes(world.resolve(key)));
        var path=world.resolve(REGION).resolve(AT.regionFilename());byte[] old=Files.readAllBytes(path);
        var saved=new LinkedHashMap<String,byte[]>();var owner=SavedWorldStart.openWithPlayerPoseContinuity(world);
        try(var storage=Executors.newSingleThreadExecutor();var alpha=owner.reservePlayer(ALPHA);var beta=owner.reservePlayer(BETA);var third=owner.reservePlayer(late)){
            var ap=storage.submit(alpha::prepare).get();var bp=storage.submit(beta::prepare).get();var cp=storage.submit(third::prepare).get();
            var a=joined(ap,ALPHA,501);var b=joined(bp,BETA,502);var c=joined(cp,late,503);
            var aa=ap.realmAnchor(ALPHA,a);var ba=bp.realmAnchor(BETA,b);var ca=cp.realmAnchor(late,c);
            var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
            var disk=owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
            var requests=new ArrayList<TicketedStockChunks.Storage.SaveRequest>();
            for(var at:List.of(AT,NEIGHBOR)){
                var prior=disk.load(at).orElseThrow().document();var fields=new LinkedHashMap<>(prior.tag().children());
                fields.put("LastUpdate",new LongTag(12013));fields.put("InhabitedTime",new LongTag(14000));
                requests.add(new TicketedStockChunks.Storage.SaveRequest(at,prior,prior.withTag(new CompoundTag(fields)),new AtomicBoolean(true)));
            }
            var release=new java.util.concurrent.CountDownLatch(1);storage.submit(()->{release.await();return null;});
            var bad=world.resolve(stats(A));
            try{
                var snapshot=alpha.checkpointLiveStockSnapshot(ALPHA,close(a,aa,8.625),new PlayerInventory<>(),0,
                        new StockPlayVitals(a.savedData()),null,null,statistics(4).saveJson(),advancement("2026-12-23 11:00:01 +0000"));
                var failed=alpha.queueCheckpoint(snapshot,storage);Files.delete(bad);Files.createDirectory(bad);
                beta.drainedLiveStock(BETA,close(b,ba,8.875),new PlayerInventory<>(),null,0,new StockPlayVitals(b.savedData()));
                beta.stageStatistics(BETA,statistics(9).saveJson());beta.stageAdvancements(BETA,advancement("2026-12-23 11:00:02 +0000"));
                var accepted=beta.queueOrdinaryDeparture(storage).orElseThrow();
                try{
                    if(single){var row=requests.getFirst();disk.save(row.position(),row.expected(),row.updated(),row.permit());}
                    else disk.beginOrdinaryRegion(requests).orElseThrow().await();
                    throw new AssertionError("kernel size limit did not refuse terrain");
                }catch(SavedWorldStart.SaveWriteUncertain fence){
                    check(fence.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN,"wrong terrain fence");
                    check(fence.getCause().toString().toLowerCase(java.util.Locale.ROOT).contains("file too large"),"not actual kernel refusal: "+fence.getCause());
                }
                check(Arrays.equals(old,Files.readAllBytes(path)),"full physical terrain before-image differs");
                if(changed){
                    // A changed timestamp, even though all selected chunk
                    // bodies remain readable, is not the proven exact file.
                    try(var file=java.nio.channels.FileChannel.open(path,java.nio.file.StandardOpenOption.WRITE)){
                        file.write(java.nio.ByteBuffer.wrap(new byte[]{(byte)(old[4096]^1)}),4096);file.force(true);
                    }
                }
                third.drainedLiveStock(late,close(c,ca,9.125),new PlayerInventory<>(),null,0,new StockPlayVitals(c.savedData()));
                third.stageStatistics(late,statistics(11).saveJson());third.stageAdvancements(late,advancement("2026-12-23 11:00:03 +0000"));
                var lateWrite=third.queueOrdinaryDeparture(storage).orElseThrow();
                release.countDown();refuses(failed::get,null);
                if(changed)refuses(accepted::get,"fenced");else check(accepted.get(),"preaccepted independent player did not drain");
                refuses(lateWrite::get,"fenced");
                if(!changed)for(var key:List.of(nbt(B),stats(B),adv(B))){
                    var got=Files.readAllBytes(world.resolve(key));check(!Arrays.equals(before.get(key),got),"accepted player file unchanged");saved.put(key,got);
                }
                try{owner.reservePlayer(BETA).close();throw new AssertionError("new session admitted on fenced world");}
                catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
                try{disk.save(AT,requests.getFirst().expected(),requests.getFirst().updated(),new AtomicBoolean(true));
                    throw new AssertionError("ordinary terrain writer lost its fence");}
                catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
            }finally{
                release.countDown();
                if(Files.isDirectory(bad)){Files.delete(bad);Files.write(bad,before.get(stats(A)));}
            }
        }finally{owner.close();}
        if(changed)Files.write(path,old); // restore only the deliberately changed fixture byte
        check(Arrays.equals(old,Files.readAllBytes(path)),"independent player changed terrain");
        try(var cold=SavedWorldStart.openWithPlayerPoseContinuity(world)){
            for(var row:before.entrySet())check(Arrays.equals(saved.getOrDefault(row.getKey(),row.getValue()),
                    Files.readAllBytes(world.resolve(row.getKey()))),"cold player family differs "+row.getKey());
            try(var next=cold.reservePlayer(BETA)){}
        }
        System.out.println("actual "+mode+" kernel terrain refusal, exact full before-image, "+(changed?"changed proof refused":"only preaccepted player family durable")+", cold metadata/terrain/player files");
    }

    private static LoginConfigurationSession.Result verified(UUID id,String name){
        return new LoginConfigurationSession.Result(new LoginPackets.Profile(id,name,List.of()),
                ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    }
    private static String nbt(UUID id){return "players/data/"+id+".dat";}
    private static String stats(UUID id){return "players/stats/"+id+".json";}
    private static String adv(UUID id){return "players/advancements/"+id+".json";}
    private static PlayerStatistics statistics(int count){var s=new PlayerStatistics(false);s.awardCustom("jump",count);return s;}
    private static byte[] advancement(String t)throws IOException{
        return ProgressJson.advancements(Map.of("minecraft:story/root",Map.of("criteria",Map.of("done",t),"done",true)),
                MinecraftProtocol.DATA_VERSION,1<<20);
    }
    private static void setupPlayer(Path world,UUID id,double z)throws IOException{
        var previous=new CompoundTag(Map.of("FixtureExtra",new StringTag(id.toString()),"SelectedItemSlot",new IntTag(0)));
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(id,
                PlayerSaveFiles.withPose(previous,DIM,new SavedPlayerPosition.Position(8.5,64,z),
                        new SavedPlayerPosition.Rotation(90,0)));
        new PlayerStatisticsFiles(world).save(id,statistics(3));
        new PlayerProgressFiles(world).saveAdvancementsSnapshot(id,advancement("2026-12-23 11:00:00 +0000"),bytes->{});
    }

    private static void exercise(Path root)throws Exception{
        Path world=Files.createDirectory(root.resolve("world")),rescue=Files.createDirectory(root.resolve("journal"));
        SavedWorldStartTest.setUp(world);
        setupPlayer(world,A,8.5);setupPlayer(world,B,8.75);
        var original=new LinkedHashMap<String,byte[]>();
        for(String key:List.of(nbt(A),stats(A),adv(A),nbt(B),stats(B),adv(B),LEVEL,CLOCK))
            original.put(key,Files.readAllBytes(world.resolve(key)));
        Path terrain=world.resolve(REGION).resolve(AT.regionFilename());
        byte[] rawBefore=Files.readAllBytes(terrain),neighbor=record(world,NEIGHBOR);
        byte[] heldJournal,terrainAfter;
        var good=new LinkedHashMap<String,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20);
            var storage=Executors.newSingleThreadExecutor();
            var alpha=owner.reservePlayer(ALPHA);var beta=owner.reservePlayer(BETA)){
            var aPrepared=storage.submit(alpha::prepare).get();var bPrepared=storage.submit(beta::prepare).get();
            var a=joined(aPrepared,ALPHA,481);var b=joined(bPrepared,BETA,482);
            var aAnchor=aPrepared.realmAnchor(ALPHA,a);var bAnchor=bPrepared.realmAnchor(BETA,b);

            var disk=storage.submit(()->{
                var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                        world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
                return owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
            }).get();
            var loaded=storage.submit(()->disk.load(AT).orElseThrow().document()).get();
            var fields=new LinkedHashMap<>(loaded.tag().children());
            fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION-1));
            var invalid=loaded.withTag(new CompoundTag(fields));
            // Real ordinary host-side position/version admission, before journal or physical writes.
            refuses(()->storage.submit(()->{disk.save(AT,loaded,invalid,new AtomicBoolean(true));return null;}).get(),
                    "mismatched position or version");
            check(Arrays.equals(rawBefore,Files.readAllBytes(terrain)),"invalid terrain rewrote region");
            check(read(rescue).batches().isEmpty(),"invalid terrain was journaled");

            // As in the ordinary grouped checkpoint path, this player's bad progress destination
            // refuses the entire player family, not any healthy peer or stock realm.
            Path bad=world.resolve(stats(A));Files.delete(bad);Files.createDirectory(bad);
            try{
                owner.rescueTick(12001);
                var denied=alpha.checkpointLiveStockSnapshot(ALPHA,close(a,aAnchor,8.625),new PlayerInventory<>(),0,
                        new StockPlayVitals(a.savedData()),null,null,statistics(4).saveJson(),
                        advancement("2026-12-23 11:00:01 +0000"));
                refuses(()->storage.submit(()->{alpha.writeCheckpoint(denied);return null;}).get(),null);
                check(Files.isDirectory(bad),"invalid supplied progress target was replaced");
                check(Arrays.equals(original.get(nbt(A)),Files.readAllBytes(world.resolve(nbt(A)))),"failed player's NBT changed");
                check(Arrays.equals(original.get(adv(A)),Files.readAllBytes(world.resolve(adv(A)))),"failed player's advancements changed");
                check(read(rescue).batches().isEmpty(),"failed player preflight was journaled");
                // That UUID remains fenced for the rest of the live owner.
                refuses(()->storage.submit(()->{alpha.writeCheckpoint(denied);return null;}).get(),"unavailable");
            }finally{
                Files.delete(bad);Files.write(bad,original.get(stats(A)));
                alpha.closeAfterPlayShutdown();
            }

            // A second, fully prepared ordinary player drains and publishes its actual family
            // through the same serial storage lane and the same rescue owner after the failure.
            owner.rescueTick(12002);
            beta.drainedLiveStock(BETA,close(b,bAnchor,8.75),new PlayerInventory<>(),null,0,new StockPlayVitals(b.savedData()));
            beta.stageStatistics(BETA,statistics(9).saveJson());
            beta.stageAdvancements(BETA,advancement("2026-12-23 11:00:02 +0000"));
            storage.submit(()->{beta.flush();return null;}).get();
            for(String key:List.of(nbt(B),stats(B),adv(B))){
                byte[] updated=Files.readAllBytes(world.resolve(key));
                check(!Arrays.equals(original.get(key),updated),"healthy player did not save "+key);
                good.put(key,updated);
            }
            check(new PlayerStatisticsFiles(world).load(B,false).orElseThrow().value("minecraft:custom","minecraft:jump")==9,
                    "healthy stats not persisted");
            try(var next=owner.reservePlayer(BETA)){}
            try{owner.reservePlayer(ALPHA).close();throw new AssertionError("failed player's live UUID was admitted again");}
            catch(IOException expected){check(expected.getMessage().contains("inspection"),"wrong UUID fence");}

            // A valid save of the same terrain ticket still succeeds: no uncertain publication
            // was performed by the earlier preflight refusal.
            owner.rescueTick(12003);
            fields=new LinkedHashMap<>(loaded.tag().children());
            fields.put("LastUpdate",new LongTag(12003));
            var updated=loaded.withTag(new CompoundTag(fields));
            storage.submit(()->{disk.save(AT,loaded,updated,new AtomicBoolean(true));return null;}).get();
            terrainAfter=record(world,AT);
            check(Arrays.equals(updated.bytes(),terrainAfter),"valid same-position retry did not save terrain");
            check(Arrays.equals(neighbor,record(world,NEIGHBOR)),"valid retry changed adjacent terrain");

            // Ordinary world metadata is not fenced by a per-player preflight failure either.
            var plan=owner.prepareStockClockSave();var start=plan.start();
            long time=start.metadata().time()+1;var clocks=start.clocks().tick(true,true);
            owner.rescueTick(time);
            plan.checkpoint(time,clocks,30001,null);
            for(String key:List.of(LEVEL,CLOCK)){
                byte[] bytes=Files.readAllBytes(world.resolve(key));good.put(key,bytes);
                check(!Arrays.equals(original.get(key),bytes),"healthy metadata not saved: "+key);
            }

            var parsed=read(rescue);
            check(parsed.batches().size()==3,"unexpected admitted batches "+parsed.batches().size());
            check(parsed.batches().get(0).records().stream().map(RescueJournalFrames.Record::key).toList()
                    .equals(List.of(nbt(B),stats(B),adv(B))),"healthy player family not grouped");
            check(parsed.batches().get(1).records().size()==1&&parsed.batches().get(1).records().getFirst().key().equals(TERRAIN),
                    "wrong valid terrain journal record");
            var keys=parsed.batches().stream().flatMap(batch->batch.records().stream()).map(RescueJournalFrames.Record::key).toList();
            check(keys.stream().noneMatch(k->k.contains(A.toString()))&&keys.containsAll(good.keySet()),"failed player leaked into journal");
            for(var batch:parsed.batches())for(var row:batch.records())if(good.containsKey(row.key()))
                check(Arrays.equals(good.get(row.key()),row.payload()),"journal differs from healthy save "+row.key());
            heldJournal=Files.readAllBytes(rescue.resolve(LOG));
            check(!owner.checkpointDrainedRescue(),"failed session allowed clean-stop journal retirement");
        }
        check(Arrays.equals(heldJournal,Files.readAllBytes(rescue.resolve(LOG))),"failed player caused healthy journal loss");
        for(String key:List.of(nbt(A),stats(A),adv(A)))
            check(Arrays.equals(original.get(key),Files.readAllBytes(world.resolve(key))),"failed player's files changed "+key);
        // Model prior durable images in this disposable save; real startup recovers only the
        // healthy accepted records, not any rejected host inputs.
        for(String key:good.keySet())Files.write(world.resolve(key),original.get(key));
        Files.write(terrain,rawBefore);
        try(var reopened=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)){
            for(var row:good.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(world.resolve(row.getKey()))),"cold healthy file lost "+row.getKey());
            check(Arrays.equals(terrainAfter,record(world,AT))&&Arrays.equals(neighbor,record(world,NEIGHBOR)),"cold terrain differs");
            for(String key:List.of(nbt(A),stats(A),adv(A)))
                check(Arrays.equals(original.get(key),Files.readAllBytes(world.resolve(key))),"cold startup changed failed player");
        }
        try(var dirs=Files.newDirectoryStream(rescue,"applied-*")){
            var it=dirs.iterator();check(it.hasNext(),"healthy journal archive missing");
            check(Arrays.equals(heldJournal,Files.readAllBytes(it.next().resolve(LOG))),"healthy archive differs");
            check(!it.hasNext(),"duplicate archive");
        }
    }

    private static PlayerPlacement.Join joined(SavedWorldStart.Prepared prepared,LoginConfigurationSession.Result verified,int id)throws Exception{
        var placement=prepared.begin(verified,()->17);
        check(placement.tick()==PlayerPlacement.State.READY,"fixture placement unavailable");
        return placement.commit(()->id);
    }
    private static BoundedPlayTranscript.CloseInfo close(PlayerPlacement.Join join,PlaySavedRealmTransfer.Anchor anchor,double x){
        var p=new Vec3(x,join.position().y(),join.position().z());
        var facing=new AuthoritativeMovement.Angles(join.rotation().yaw(),join.rotation().pitch());
        var physics=new AuthoritativeMovement.Physics(p,new Vec3(0,0,0),true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,facing,AuthoritativeMovement.Profile.SURVIVAL,
                p,p,new Vec3(0,0,0),10,0,0,false,0,true,false);
        return new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,motion,Optional.empty(),Optional.of(anchor));
    }
    private static byte[] record(Path world,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
            return region.read(at).orElseThrow();
        }
    }
    private static RescueJournalFrames.Read read(Path rescue)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(rescue.resolve(LOG)));
        check(parsed.problem()==null&&parsed.torn()==0,"invalid active journal");return parsed;
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void refuses(Action action,String message)throws Exception{
        try{action.run();}
        catch(ExecutionException failed){
            if(failed.getCause() instanceof IOException e&&(message==null||e.getMessage().contains(message)))return;
            throw new AssertionError("wrong storage failure",failed);
        }
        throw new AssertionError("owner accepted failed save");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
