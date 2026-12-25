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
        Path root=Files.createTempDirectory("ordinary-save-isolation-");
        try{exercise(root);}
        finally{try(var paths=Files.walk(root)){
            for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }}
        System.out.println("OrdinarySavePreflightIsolationTest: rejected terrain preflight, per-player refusal, healthy peer/world/terrain save and exact cold recovery");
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
