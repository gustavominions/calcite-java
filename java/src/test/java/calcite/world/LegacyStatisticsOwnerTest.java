package calcite.world;

import calcite.data.ProgressJson;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.Executors;

public final class LegacyStatisticsOwnerTest {
    private static final UUID ID=new UUID(620,22);
    private static final String NAME="legacy_peer";
    private static final LoginConfigurationSession.Result VERIFIED=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(ID,NAME,List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final String NBT="players/data/"+ID+".dat",STATS="players/stats/"+ID+".json",
            LEGACY="players/stats/"+NAME+".json",ADV="players/advancements/"+ID+".json";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("calcite-legacy-statistics-owner");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            var prior=new CompoundTag(Map.of("SelectedItemSlot",new IntTag(0)));
            new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).save(ID,PlayerSaveFiles.withPose(prior,
                    "minecraft:overworld",new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
            var files=new PlayerStatisticsFiles(root);
            var original=stats(3);
            files.save(ID,original);
            var current=root.resolve(STATS);var legacy=root.resolve(LEGACY);
            byte[] originalBytes=Files.readAllBytes(current);
            Files.move(current,legacy);Files.setLastModifiedTime(legacy,STAMP);
            // The detached reader and a cancelled reserved preparation never move the name.
            assert new PlayerProgressFiles(root).loadStatistics(ID,NAME).isPresent();
            assert Files.exists(legacy)&&!Files.exists(current);
            try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(root);var abandoned=owner.reservePlayer(VERIFIED)){
                abandoned.prepare();
                assert Files.exists(legacy)&&!Files.exists(current);
            }
            byte[] after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
                var prepared=storage.submit(lease::prepare).get();
                assert Files.exists(legacy)&&!Files.exists(current);
                var placement=prepared.begin(VERIFIED,()->17);
                assert placement.tick()==PlayerPlacement.State.READY;
                assert Files.exists(legacy)&&!Files.exists(current);
                var joined=placement.commit(()->481);
                assert prepared.savedStatistics(VERIFIED,joined).isPresent();
                assert !Files.exists(legacy)&&Files.isRegularFile(current):"committed owner did not migrate legacy statistics";
                assert Arrays.equals(originalBytes,Files.readAllBytes(current));
                assert Files.getLastModifiedTime(current).equals(STAMP);
                assert files.load(ID,false).orElseThrow().value("minecraft:custom","minecraft:jump")==3;
                assert read(logs).batches().isEmpty():"locate is a rename, not a new statistics snapshot";
                var anchor=prepared.realmAnchor(VERIFIED,joined);
                var vitals=new StockPlayVitals(joined.savedData());
                // A first unchanged statistics checkpoint sees the already migrated exact UUID image.
                owner.rescueTick(92);
                var first=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),
                        0,vitals,null,null,original.saveJson(),null);
                storage.submit(()->{lease.writeCheckpoint(first);return null;}).get();
                var journal=read(logs);
                assert journal.batches().size()==1;
                assert journal.batches().getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT));
                assert Files.getLastModifiedTime(current).equals(STAMP);
                var changed=stats(9);
                var advancements=ProgressJson.advancements(Map.of("minecraft:story/root",Map.of(
                        "criteria",Map.of("done","2026-12-23 11:00:01 +0000"),"done",true)),
                        MinecraftProtocol.DATA_VERSION,1<<20);
                owner.rescueTick(93);
                var next=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.75),new PlayerInventory<>(),
                        0,vitals,null,null,changed.saveJson(),advancements);
                storage.submit(()->{lease.writeCheckpoint(next);return null;}).get();
                after=Files.readAllBytes(current);
                var batch=read(logs).batches().getLast();
                assert batch.tick()==93;
                assert batch.records().stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT,STATS,ADV));
                assert Arrays.equals(batch.records().get(1).payload(),after);
                assert Arrays.equals(batch.records().get(2).payload(),Files.readAllBytes(root.resolve(ADV)));
                assert files.load(ID,false).orElseThrow().value("minecraft:custom","minecraft:jump")==9;
                lease.closeAfterPlayShutdown();
            }
            Files.delete(current);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,Files.readAllBytes(current))&&Files.notExists(legacy);
                assert files.load(ID,false).orElseThrow().value("minecraft:custom","minecraft:jump")==9;
            }
            // A separate, older filename that already exists is not deleted or substituted
            // when this player's UUID file is available.
            Files.write(legacy,originalBytes);
            try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var lease=world.reservePlayer(VERIFIED)){
                var prepared=lease.prepare();
                var placement=prepared.begin(VERIFIED,()->17);
                assert placement.tick()==PlayerPlacement.State.READY;
                var joined=placement.commit(()->481);
                assert prepared.savedStatistics(VERIFIED,joined).isPresent();
                assert Arrays.equals(originalBytes,Files.readAllBytes(legacy));
                assert Arrays.equals(after,Files.readAllBytes(current));
                lease.closeAfterPlayShutdown();
            }
            System.out.println("LegacyStatisticsOwnerTest: actual committed reservation moves exact old name, no move on cancelled prepare, current UUID wins, unchanged checkpoint skips progress, exact changed family journal and cold replay");
        }finally{try(var files=Files.walk(scratch)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static RescueJournalFrames.Read read(Path logs)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert parsed.problem()==null&&parsed.torn()==0;return parsed;
    }
    private static PlayerStatistics stats(int jump){var stats=new PlayerStatistics(false);stats.awardCustom("jump",jump);return stats;}
    private static BoundedPlayTranscript.CloseInfo close(PlayerPlacement.Join joined,PlaySavedRealmTransfer.Anchor anchor,double x){
        var p=new Vec3(x,joined.position().y(),joined.position().z());
        var facing=new AuthoritativeMovement.Angles(joined.rotation().yaw(),joined.rotation().pitch());
        var physics=new AuthoritativeMovement.Physics(p,new Vec3(0,0,0),true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,facing,AuthoritativeMovement.Profile.SURVIVAL,
                p,p,new Vec3(0,0,0),10,0,0,false,0,true,false);
        return new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,motion,Optional.empty(),Optional.of(anchor));
    }
}
