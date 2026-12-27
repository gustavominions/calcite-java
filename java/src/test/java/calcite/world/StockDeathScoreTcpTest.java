package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.SetScore;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual ordinary stock border death; same live saved scoreboard owner, not a command or artificial death. */
public final class StockDeathScoreTcpTest {
    private static final UUID SERVER=new UUID(796,20);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(796,21),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(796,22),"Steve",List.of());
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var map=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(map);
    }
    private static void eq(Object x,Object y){if(!Objects.equals(x,y))throw new AssertionError(x+" != "+y);}
    private static CompoundTag board(){
        var objectives=new ArrayList<Tag>();
        for(String name:List.of("first","hidden","new"))objectives.add(row("Name",str(name),"CriteriaName",str("deathCount"),"DisplayName",str(name)));
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,List.of(
                row("Name",str(A.name()),"Objective",str("first"),"Score",new IntTag(Integer.MAX_VALUE)),
                row("Name",str(A.name()),"Objective",str("hidden"),"Score",new IntTag(5)))),
                "DisplaySlots",row("sidebar",str("first"),"list",str("new")));
    }
    private static List<SetScore> expected(){
        return List.of(new SetScore(A.name(),"first",Integer.MIN_VALUE,Optional.empty(),Optional.empty()),
                new SetScore(A.name(),"new",1,Optional.empty(),Optional.empty()));
    }
    private static String name(byte[] p)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());
    }
    private record Peer(SavedWorldTcpAdmissionTest.Client client,ArrayDeque<byte[]> scores){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,boolean requireChunk)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        eq(Arrays.equals(c.read(),ConfigurationPackets.finish()),true);c.send(ConfigurationPackets.acceptedFinish());
        var seen=new ArrayDeque<byte[]>();boolean position=false;
        for(int i=0;i<1024;i++){
            byte[] packet=c.read();
            switch(name(packet)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));position=true;}
                case "set_score"->seen.add(packet);
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return new Peer(c,seen);}
                default->{}
            }
            // A saved-dead client can stay on its death screen without a
            // chunk batch; the initial placed Play and scoreboard are enough.
            if(!requireChunk&&position&&seen.size()>=2)return new Peer(c,seen);
        }
        throw new AssertionError("no initial stock Play");
    }
    private static void expect(Peer peer,boolean skipOld)throws Exception{
        var expected=expected();int found=0;
        for(int i=0;i<2048&&found<expected.size();i++){
            byte[] raw=peer.scores.pollFirst();
            if(raw==null){raw=peer.client.read();if(!name(raw).equals("set_score"))continue;}
            var score=(SetScore)PlayScoreboardPackets.decode(raw);
            if(skipOld&&score.holder().equals(A.name())&&score.objective().equals("first")&&score.score()==Integer.MAX_VALUE)continue;
            eq(score,expected.get(found));eq(Arrays.equals(raw,expected.get(found).encode()),true);found++;
        }
        eq(found,2);
    }
    private static void drain(Peer peer)throws Exception{
        if(!peer.scores.isEmpty())throw new AssertionError("unexpected extra score packets");
        try{
            for(;;){
                byte[] packet=peer.client.read();
                if(name(packet).equals("set_score"))throw new AssertionError("duplicate death score "+PlayScoreboardPackets.decode(packet));
                if(name(packet).equals("disconnect"))return;
            }
        }catch(java.io.EOFException departed){}
    }
    private static void play(Path assets,Path world,Path logs,boolean live)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var strike=new AtomicBoolean();
        var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var ownerRef=new AtomicReference<PreparedCohortService.TicketedWorld>();
        var tick=new AtomicLong();var scores=new AtomicReference<StockScoreboardCommands>();
        var observer=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld owner){
                ownerRef.set(owner);
                if(!live)try{
                    var border=owner.border("minecraft:overworld");
                    border.setSize(PreparedWorldBorder.MAX_SIZE,0);border.setDamage(true,5);border.setDamage(false,.2);
                }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                var functions=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->functions.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("unexpected function command "+cmd);}));
            }
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> players)throws java.io.IOException{
                playing.set(players);tick.set(now);
                if(strike.getAndSet(false)){
                    var steve=players.stream().filter(p->p.id().equals(B.id())).findFirst().orElseThrow();
                    var pos=steve.motion().position();var border=ownerRef.get().border("minecraft:overworld");
                    border.setCenter(pos.x(),pos.z());border.setSize(3,0);border.setDamage(true,0);border.setDamage(false,2);
                }
                return !stop.get();
            }
            public List<byte[]> scoreboardJoinState()throws java.io.IOException{return scores.get().joinSnapshot();}
        };
        var out=new LiveBlockPublications();var actual=LocatorStockWorldFixture.factory(assets,registry,out,rate);
        var factory=new PreparedCohortService.TicketedWorldFactory(){
            public PreparedCohortService.TicketedWorld open(SavedWorldStart owner)throws java.io.IOException{
                scores.set(StockScoreboardCommands.open(owner));return actual.open(owner);
            }
            public PreparedCohortService.TicketedWorld open(SavedWorldStart owner,ExecutorService storage)throws java.io.IOException{
                scores.set(StockScoreboardCommands.open(owner));return actual.open(owner,storage);
            }
            public Optional<StockScoreboardCommands> passiveScoreboard(){return Optional.ofNullable(scores.get());}
        };
        var current=new WireServer.Status(2,0,"death score fixture");
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                    (player,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(player)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,out,null,new PreparedCohortService.RescueOptions(logs,32L<<20)));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,addr,A,live);
                Peer b=live?join(sb,addr,B,true):null;
                if(live){
                    SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);strike.set(true);
                    expect(a,true);expect(b,true);
                    StockStorageLootJournalWitness.verifyKey(logs,world.resolve(KEY),KEY,1);
                }else expect(a,false); // native join snapshot, not a new death
                long until=tick.get()+5;SavedWorldTcpAdmissionTest.until(()->tick.get()>=until);
                stop.set(true);drain(a);if(b!=null)drain(b);
            }catch(Throwable failure){failure.printStackTrace();throw failure;}
            finally{
                stop.set(true);var result=drive.get(40,TimeUnit.SECONDS);
                eq(result.exits().size(),live?2:1);
                if(!result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()))
                    throw new AssertionError("peer exits live="+live+": "+result.exits());
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured),temp=Files.createTempDirectory("native-death-score-tcp");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("rescue"));
            StockWorldInitializer.createFlat(world,assets,42);
            var spawn=LevelDatFile.readCurrent(world).spawn().pos();
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var vitals=row("Health",new FloatTag(p.equals(A)?1:20),"foodLevel",new IntTag(15),"foodSaturationLevel",new FloatTag(0),
                        "Air",new ShortTag((short)300));
                saves.save(p.id(),PlayerSaveFiles.withPose(vitals,"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(A)?8:0),spawn.y(),spawn.z()+.5),
                        new SavedPlayerPosition.Rotation(0,0)));
            }
            Path file=world.resolve(KEY);WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),board(),ignored->{});
            play(assets,world,logs,true);
            byte[] after=Files.readAllBytes(file);
            var loaded=saves.load(A.id()).orElseThrow().data();
            eq(loaded.children().get("Health"),new FloatTag(0));
            try(var owner=SavedWorldStart.open(world)){
                eq(owner.scoreReader().score(A.name(),"first"),OptionalInt.of(Integer.MIN_VALUE));
                eq(owner.scoreReader().score(A.name(),"hidden"),OptionalInt.of(6));
                eq(owner.scoreReader().score(A.name(),"new"),OptionalInt.of(1));
                eq(owner.scoreReader().score(B.name(),"first"),OptionalInt.empty());
            }
            // The actual dead NBT is retained. Put its fixture pose at the
            // known safe spawn for cold admission; health/death state unchanged.
            saves.save(A.id(),PlayerSaveFiles.withPose(loaded,"minecraft:overworld",
                    new SavedPlayerPosition.Position(spawn.x()+.5,spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            play(assets,world,Files.createDirectory(temp.resolve("cold-rescue")),false);
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            System.out.println("actual ordinary border death: two peers, 4 exact tracked bodies, one durable scoreboard cut, hidden increment and cold saved-dead rejoin unchanged");
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
