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
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

public final class PlayerDisconnectFamilyTest {
    private static final UUID ID=new UUID(506,203);
    private static final LoginConfigurationSession.Result VERIFIED=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(ID,"DepartingCheckpoint",List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final String NBT="players/data/"+ID+".dat",STATS="players/stats/"+ID+".json",
            ADV="players/advancements/"+ID+".json";

    public static void main(String[] args)throws Exception{
        if(args.length!=0){
            child(Path.of(args[0]),Boolean.parseBoolean(args[1]));
            Runtime.getRuntime().halt(0); // deliberately leave world lease/writer to OS process exit
        }
        var scratch=Files.createTempDirectory("departing-family");
        try{
            crash(Files.createDirectory(scratch.resolve("ordinary")),false);
            crash(Files.createDirectory(scratch.resolve("resident")),true);
            refusal(Files.createDirectory(scratch.resolve("refused")));
            var fresh=scratch.resolve("fresh/players/data");
            new PlayerSaveFiles(fresh,Clock.systemUTC()).save(ID,new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))));
            assert new PlayerSaveFiles(fresh,Clock.systemUTC()).load(ID).isPresent();
            System.out.println("PlayerDisconnectFamilyTest: two killed JVMs, exact grouped first/resident saves, cold family restore and refused progress preflight");
        }finally{
            try(var files=Files.walk(scratch)){
                for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }

    private record Before(byte[] nbt,byte[] stats,byte[] adv){}
    private static Before setup(Path folder)throws Exception{
        var world=Files.createDirectory(folder.resolve("world"));
        Files.createDirectory(folder.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(ID,PlayerSaveFiles.withPose(
                new CompoundTag(Map.of("FixtureExtra",new StringTag("keep"))),"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
        new PlayerStatisticsFiles(world).save(ID,stats(3));
        new PlayerProgressFiles(world).saveAdvancementsSnapshot(ID,adv(0),bytes->{});
        return new Before(Files.readAllBytes(world.resolve(NBT)),Files.readAllBytes(world.resolve(STATS)),Files.readAllBytes(world.resolve(ADV)));
    }

    private static void child(Path folder,boolean priorCheckpoint)throws Exception{
        var world=folder.resolve("world");
        var owner=SavedWorldStart.openWithRescueJournal(world,folder.resolve("rescue"),"world",16<<20);
        var storage=Executors.newSingleThreadExecutor();
        var lease=owner.reservePlayer(VERIFIED);
        var prepared=storage.submit(lease::prepare).get();
        var placement=prepared.begin(VERIFIED,()->17);
        assert placement.tick()==PlayerPlacement.State.READY;
        var joined=placement.commit(()->481);
        var anchor=prepared.realmAnchor(VERIFIED,joined);
        var vitals=new StockPlayVitals(joined.savedData());
        if(priorCheckpoint){
            owner.rescueTick(41);
            var snapshot=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    vitals,null,null,stats(4).saveJson(),adv(1));
            storage.submit(()->{lease.writeCheckpoint(snapshot);return null;}).get();
        }
        owner.rescueTick(42);
        lease.drainedLiveStock(VERIFIED,close(joined,anchor,8.75),new PlayerInventory<>(),null,0,vitals);
        lease.stageStatistics(VERIFIED,stats(9).saveJson());
        lease.stageAdvancements(VERIFIED,adv(2));
        // The owner kept advancing while the detached save waited on the storage lane.
        owner.rescueTick(90);
        storage.submit(()->{lease.flush();return null;}).get();
        // UUID is really released after all three durable saves, not at NBT alone.
        try(var next=owner.reservePlayer(VERIFIED)){}
    }

    private static void crash(Path folder,boolean priorCheckpoint)throws Exception{
        var before=setup(folder);
        var java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var childLog=folder.resolve("child.log");
        var process=new ProcessBuilder(java,"-ea","-XX:-UsePerfData","-Xmx256m","-cp",System.getProperty("java.class.path"),
                PlayerDisconnectFamilyTest.class.getName(),folder.toString(),Boolean.toString(priorCheckpoint))
                .redirectErrorStream(true).redirectOutput(childLog.toFile()).start();
        if(!process.waitFor(20,TimeUnit.SECONDS)){process.destroyForcibly();throw new AssertionError("child did not stop");}
        assert process.exitValue()==0:Files.readString(childLog);
        var world=folder.resolve("world");
        byte[] current=Files.readAllBytes(world.resolve(NBT)),stats=Files.readAllBytes(world.resolve(STATS)),
                adv=Files.readAllBytes(world.resolve(ADV));
        var parsed=read(folder);
        assert parsed.batches().size()==(priorCheckpoint?2:1);
        var records=parsed.batches().getLast().records();
        assert records.stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT,STATS,ADV));
        assert parsed.batches().getLast().tick()==42:"departing journal used the disk lane tick";
        assert records.stream().allMatch(r->r.tick()==42);
        assert Arrays.equals(records.get(0).payload(),current)&&Arrays.equals(records.get(1).payload(),stats)
                &&Arrays.equals(records.get(2).payload(),adv);
        var prior=priorCheckpoint?parsed.batches().getFirst().records().getFirst().payload():before.nbt;
        assert Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),prior);
        assert new PlayerStatisticsFiles(world).load(ID,false).orElseThrow().value("minecraft:custom","minecraft:jump")==9;
        assert Arrays.equals(adv,adv(2));
        var player=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).load(ID).orElseThrow().data();
        assert SavedPlayerPosition.read(player).position().orElseThrow().x()==8.75;
        // Concrete crash boundary: JVM exited without closing the journal; model old
        // disk images independently and use the real cold startup to recover the family.
        Files.write(world.resolve(NBT),before.nbt);
        Files.write(world.resolve(STATS),before.stats);
        Files.write(world.resolve(ADV),before.adv);
        try(var reopened=SavedWorldStart.openWithRescueJournal(world,folder.resolve("rescue"),"world",16<<20)){
            assert Arrays.equals(Files.readAllBytes(world.resolve(NBT)),current);
            assert Arrays.equals(Files.readAllBytes(world.resolve(STATS)),stats);
            assert Arrays.equals(Files.readAllBytes(world.resolve(ADV)),adv);
            assert Arrays.equals(Files.readAllBytes(world.resolve(NBT+"_old")),prior);
        }
    }

    private static void refusal(Path folder)throws Exception{
        var before=setup(folder);var world=folder.resolve("world");
        try(var owner=SavedWorldStart.openWithRescueJournal(world,folder.resolve("rescue"),"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var placement=prepared.begin(VERIFIED,()->17);
            assert placement.tick()==PlayerPlacement.State.READY;
            var joined=placement.commit(()->481);
            var anchor=prepared.realmAnchor(VERIFIED,joined);
            lease.drainedLiveStock(VERIFIED,close(joined,anchor,8.75),new PlayerInventory<>(),null,0,new StockPlayVitals(joined.savedData()));
            lease.stageStatistics(VERIFIED,stats(9).saveJson());
            lease.stageAdvancements(VERIFIED,adv(2));
            // A malformed progress target fails before the ordinary departing NBT
            // and journal publish; its old player and remaining progress stay exact.
            var target=world.resolve(ADV);Files.delete(target);Files.createDirectory(target);
            try{storage.submit(()->{lease.flush();return null;}).get();throw new AssertionError("invalid departure admitted");}
            catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
            assert Arrays.equals(Files.readAllBytes(world.resolve(NBT)),before.nbt);
            assert Arrays.equals(Files.readAllBytes(world.resolve(STATS)),before.stats);
            assert Files.isDirectory(target)&&read(folder).batches().isEmpty();
            Files.delete(target);Files.write(target,before.adv);
            try(var unexpected=owner.reservePlayer(VERIFIED)){throw new AssertionError("failed UUID readmitted");}
            catch(IOException expected){}
        }
    }

    private static RescueJournalFrames.Read read(Path folder)throws Exception{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(folder.resolve("rescue/journal-1.bin")));
        assert parsed.problem()==null&&parsed.torn()==0;return parsed;
    }

    private static BoundedPlayTranscript.CloseInfo close(PlayerPlacement.Join joined,PlaySavedRealmTransfer.Anchor anchor,double x){
        var p=new Vec3(x,joined.position().y(),joined.position().z());
        var facing=new AuthoritativeMovement.Angles(joined.rotation().yaw(),joined.rotation().pitch());
        var physics=new AuthoritativeMovement.Physics(p,new Vec3(0,0,0),true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,facing,AuthoritativeMovement.Profile.SURVIVAL,
                p,p,new Vec3(0,0,0),10,0,0,false,0,true,false);
        return new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.PEER_EOF,motion,Optional.empty(),Optional.of(anchor));
    }
    private static PlayerStatistics stats(int value){var s=new PlayerStatistics(false);s.awardCustom("jump",value);return s;}
    private static byte[] adv(int value)throws IOException{
        var entry=new LinkedHashMap<String,Object>();
        entry.put("criteria",Map.of("done","2026-12-23 11:00:0"+value+" +0000"));
        entry.put("done",true);
        return ProgressJson.advancements(Map.of("minecraft:story/root",entry),MinecraftProtocol.DATA_VERSION,1<<20);
    }
}
