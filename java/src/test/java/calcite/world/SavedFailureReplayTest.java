package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class SavedFailureReplayTest {
    private static final UUID A=new UUID(506,180),B=new UUID(506,181),SERVER=new UUID(33,44);
    private static final LoginPackets.Profile ALPHA=new LoginPackets.Profile(A,"SaveFailA",List.of()),
            BETA=new LoginPackets.Profile(B,"SaveOkB",List.of());
    private static final String MESSAGE="Failed to save player data for SaveFailA";

    public static void main(String[] args)throws Exception{
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var scratch=Files.createTempDirectory("save-failure-replay");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            SavedWorldStartTest.setUp(world);
            var log=scratch.resolve("recording.bin");
            var failed=record(world,log,PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
            // Reuse the actual external SAVED input and independently recorded output from
            // the live failed write. Isolate the loop-phase protocol from Play rendering.
            boundaryReplay(scratch,failed);
            System.out.println("SavedFailureReplayTest: actual failed player save, healthy peer continues, native SAVED replay at loop boundaries");
        }finally{
            try(var files=Files.walk(scratch)){
                for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }

    private record Failure(CalciteInputLog.Record input,CalciteInputLog.Record output){}
    private static Failure record(Path world,Path log,PinnedVanillaRegistrySnapshot registries)throws Exception{
        var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        for(var id:List.of(A,B))saves.save(id,PlayerSaveFiles.withPose(new CompoundTag(Map.of("SelectedItemSlot",new IntTag(0))),
                "minecraft:overworld",new SavedPlayerPosition.Position(8.5,64,id.equals(A)?8.5:8.75),
                new SavedPlayerPosition.Rotation(0,0)));
        var original=world.resolve("players/data/"+A+".dat");
        byte[] before=Files.readAllBytes(original);
        var blocker=world.resolve("players/data/"+A+".dat_old");
        var stop=new AtomicBoolean();
        var players=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var rate=new TickRate();
        var tab=new PlayRecipePackets.BookTab(false,false);
        var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),
                new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var view=new PreparedJoinPresentation.OwnerView(new WireServer.Status(2,0,"fixture"),0,2,0,
                rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                        PlayLevelInfoPackets.Stack.empty()));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,1000,Duration.ofSeconds(5));
        var verifier=(LoginConfigurationSession.SessionVerifier)(name,digest,ip)->List.of(ALPHA,BETA).stream().filter(p->p.name().equals(name)).findFirst();
        try(var tape=ReplayInputTape.record(log);
            var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var observe=new PreparedCohortService.AfterTick(){
                public Optional<ReplayInputTape> inputTape(){return Optional.of(tape);}
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> current){players.set(current);return !stop.get();}
            };
            var drive=service.submit(()->PreparedCohortService.run(listener,world,registries,verifier,policy,
                    (ack,placed)->view,observe));
            try(var a=new Socket();var b=new Socket()){
                a.connect(address);a.setSoTimeout(20000);join(a,ALPHA,address.getPort());
                b.connect(address);b.setSoTimeout(20000);join(b,BETA,address.getPort());
                SavedWorldTcpAdmissionTest.until(()->players.get().size()==2);
                // Both players are fully admitted. Interfere only with A's backup, after
                // preparation, so its real detached storage write fails without clobbering A.
                Files.createDirectory(blocker);
                a.shutdownOutput();
                SavedWorldTcpAdmissionTest.until(()->players.get().size()==1&&players.get().getFirst().id().equals(B));
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                for(;;){
                    if(System.nanoTime()>until)throw new AssertionError("save completion not recorded");
                    var records=CalciteInputLog.decode(Files.readAllBytes(log)).records();
                    int saved=-1;
                    for(int i=0;i<records.size();i++)if(records.get(i).tag()==11){saved=i;break;}
                    if(saved>=0&&records.size()>saved+2&&records.get(saved+1).tag()==33&&records.get(saved+2).tag()==4)break;
                    Thread.sleep(20);
                }
                assert players.get().size()==1&&players.get().getFirst().id().equals(B);
                stop.set(true);
            }finally{stop.set(true);}
            var completion=drive.get(20,TimeUnit.SECONDS);
            assert completion.exits().stream().anyMatch(e->e.player().equals(Optional.of(A))&&!e.saved()&&e.failure().isPresent());
            assert completion.exits().stream().anyMatch(e->e.player().equals(Optional.of(B))&&e.saved());
        }
        assert Arrays.equals(before,Files.readAllBytes(original));
        Files.delete(blocker);
        try(var reopened=SavedWorldStart.open(world)){assert reopened.metadata().name().equals("Earlier world");}
        var read=CalciteInputLog.decode(Files.readAllBytes(log));
        assert read.torn()==0;
        var saved=read.records().stream().filter(r->r.tag()==11).toList();
        var expectedLine=new PacketWriter().u8(1).bool(false).string(MESSAGE,1000).toByteArray();
        assert saved.size()==1;
        assert Arrays.equals(saved.getFirst().body(),new PacketWriter().varInt(1).raw(expectedLine).toByteArray());
        var output=read.records().stream().filter(r->r.tag()==33).toList();
        assert output.size()==1&&Arrays.equals(output.getFirst().body(),expectedLine);
        return new Failure(saved.getFirst(),output.getFirst());
    }

    private static void boundaryReplay(Path scratch,Failure failed)throws Exception{
        var path=scratch.resolve("boundary.bin");
        var recording=new CalciteInputLog.Recording();
        for(long now:List.of(50L,100L)){
            recording.add(new CalciteInputLog.Record(4,new PacketWriter().varLong(now).toByteArray()));
            recording.add(new CalciteInputLog.Record(18,new byte[]{1,2,3}));
            recording.add(failed.input);recording.add(failed.output);
        }
        Files.write(path,recording.take());
        try(var replay=ReplayInputTape.replay(path)){
            var seen=new ArrayList<Long>();
            replay.replayTicks((now,tape)->{seen.add(now);assert Arrays.equals(tape.random(3),new byte[]{1,2,3});});
            assert seen.equals(List.of(50L,100L));
            assert replay.ticks()==2&&replay.compared()==2&&replay.differences()==0;
        }
        // A SAVED input is not legal where the tick's random answer was expected.
        var malformed=new CalciteInputLog.Recording();
        malformed.add(new CalciteInputLog.Record(4,new PacketWriter().varLong(50).toByteArray()));
        malformed.add(failed.input);malformed.add(failed.output);
        var bad=scratch.resolve("in-tick.bin");Files.write(bad,malformed.take());
        try(var replay=ReplayInputTape.replay(bad)){
            try{replay.replayTicks((now,tape)->tape.random(3));throw new AssertionError("accepted in-tick SAVED");}
            catch(IllegalStateException expected){assert expected.getMessage().contains("recorded 11");}
        }
        // The supplied external input must match an independent LOGGED output,
        // not simply be accepted as proof of a successful replay.
        var different=new CalciteInputLog.Recording();
        different.add(failed.input);
        different.add(new CalciteInputLog.Record(33,new PacketWriter().u8(1).bool(false).string("different",1000).toByteArray()));
        var diff=scratch.resolve("different.bin");Files.write(diff,different.take());
        try(var replay=ReplayInputTape.replay(diff)){
            replay.replayTicks((now,tape)->{throw new AssertionError("unexpected tick");});
            assert replay.compared()==1&&replay.differences()==1;
        }
    }

    private static void join(Socket socket,LoginPackets.Profile profile,int port)throws Exception{
        var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(profile,port,profile.id(),SERVER);
        assert Arrays.equals(client.read(),ConfigurationPackets.finish());
        client.send(ConfigurationPackets.acceptedFinish());
        boolean positioned=false;
        for(int i=0;i<128;i++){
            byte[] packet=client.read();
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
            if(name.equals("player_position")){
                SavedWorldTcpAdmissionTest.ack(client,PlayJoinBootstrap.readPosition(packet));
                client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                positioned=true;
            }else if(name.equals("chunk_batch_finished")){
                assert positioned;
                client.send(PlayWorldPackets.writeBatchAcknowledged(30));return;
            }
        }
        throw new AssertionError("initial chunk batch missing");
    }
}
