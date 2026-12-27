package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.*;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Ordinary existing ticketed peer turns supply real passive score values. */
public final class StockPassiveScoreCriteriaTcpTest {
    private static final UUID SERVER=new UUID(790,20);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(790,21),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(790,22),"Steve",List.of());
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var map=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(map);
    }
    private static void eq(Object x,Object y){if(!Objects.equals(x,y))throw new AssertionError(x+" != "+y);}
    private static CompoundTag board(){
        var objectives=new ArrayList<Tag>();
        for(String[] entry:new String[][]{{"hp","health"},{"hpHidden","health"},{"food","food"},{"air","air"},{"xp","xp"},{"level","level"},{"armor","armor"}})
            objectives.add(row("Name",str(entry[0]),"CriteriaName",str(entry[1]),"DisplayName",str(entry[0])));
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(0,List.of()),
                "DisplaySlots",row("sidebar",str("hp"),"list",str("food"),"below_name",str("air"),"sidebar.team.red",str("xp"),
                        "sidebar.team.blue",str("level"),"sidebar.team.gold",str("armor")));
    }
    private static List<SetScore> expected(LoginPackets.Profile p){
        int[] values=p.equals(A)?new int[]{19,15,300,20,12,2}:new int[]{20,20,300,4,0,0};
        String[] objectives={"hp","food","air","armor","xp","level"};
        var out=new ArrayList<SetScore>();
        for(int i=0;i<values.length;i++)out.add(new SetScore(p.name(),objectives[i],values[i],Optional.empty(),Optional.empty()));
        return out;
    }
    private static String name(byte[] p)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());
    }
    private record Peer(SavedWorldTcpAdmissionTest.Client client,ArrayDeque<byte[]> scores){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        eq(Arrays.equals(c.read(),ConfigurationPackets.finish()),true);c.send(ConfigurationPackets.acceptedFinish());
        var seen=new ArrayDeque<byte[]>();
        for(int i=0;i<1024;i++){
            byte[] packet=c.read();
            switch(name(packet)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "set_score"->seen.add(packet);
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return new Peer(c,seen);}
                default->{}
            }
        }
        throw new AssertionError("no initial chunk batch");
    }
    private static int expect(Peer peer,LoginPackets.Profile actor)throws Exception{
        var expected=expected(actor);int found=0;
        for(int i=0;i<1024&&found<expected.size();i++){
            byte[] raw=peer.scores.pollFirst();
            if(raw==null){raw=peer.client.read();if(!name(raw).equals("set_score"))continue;}
            var score=(SetScore)PlayScoreboardPackets.decode(raw);
            if(!score.holder().equals(actor.name()))continue;
            eq(score,expected.get(found));
            eq(Arrays.equals(raw,expected.get(found).encode()),true);found++;
        }
        eq(found,expected.size());return found;
    }
    private static void drain(Peer peer)throws Exception{
        // No additional score changes should be sent after the two
        // measured initial samples while both idle vitals remain stable.
        if(!peer.scores.isEmpty())throw new AssertionError("unexpected leftover score packets");
        try{
            for(;;){
                byte[] packet=peer.client.read();
                if(name(packet).equals("set_score"))throw new AssertionError("unexpected repeated passive body "+PlayScoreboardPackets.decode(packet));
                if(name(packet).equals("disconnect"))return;
            }
        }catch(java.io.EOFException departed){}
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured),temp=Files.createTempDirectory("native-passive-tcp");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("rescue"));
            StockWorldInitializer.createFlat(world,assets,42);
            var spawn=LevelDatFile.readCurrent(world).spawn().pos();
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                Tag equipment=p.equals(A)?row("head",row("id",str("minecraft:diamond_helmet")),
                        "chest",row("id",str("minecraft:diamond_chestplate")),"legs",row("id",str("minecraft:diamond_leggings")),
                        "feet",row("id",str("minecraft:diamond_boots"))):
                        row("head",row("id",str("minecraft:golden_helmet")),"feet",row("id",str("minecraft:iron_boots")));
                CompoundTag vitals=p.equals(A)?row("Health",new FloatTag(18.25F),"foodLevel",new IntTag(15),"foodSaturationLevel",new FloatTag(0),
                        "Air",new ShortTag((short)300),"XpTotal",new IntTag(12),"XpLevel",new IntTag(2),"equipment",equipment):
                        row("Health",new FloatTag(20),"foodLevel",new IntTag(20),"Air",new ShortTag((short)300),"equipment",equipment);
                saves.save(p.id(),PlayerSaveFiles.withPose(vitals,"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(B)?1:0),spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            Path file=world.resolve(KEY);WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),board(),ignored->{});
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
            var tick=new AtomicLong();var scores=new AtomicReference<StockScoreboardCommands>();
            var observer=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld owner){
                    var functions=new StockFunctionCommands();
                    owner.bindFunctionRunner(callback->functions.scheduled(callback,owner.functions().orElseThrow(),
                            (cmd,permission)->{throw new AssertionError("unexpected function command "+cmd);}));
                }
                public boolean continuePlaying(long now,List<PreparedCohortService.Player> players){
                    playing.set(players);tick.set(now);return !stop.get();
                }
                public List<byte[]> scoreboardJoinState()throws java.io.IOException{return scores.get().joinSnapshot();}
            };
            var out=new LiveBlockPublications();
            var actual=LocatorStockWorldFixture.factory(assets,registry,out,rate);
            var factory=new PreparedCohortService.TicketedWorldFactory(){
                public PreparedCohortService.TicketedWorld open(SavedWorldStart owner)throws java.io.IOException{
                    scores.set(StockScoreboardCommands.open(owner));return actual.open(owner);
                }
                public PreparedCohortService.TicketedWorld open(SavedWorldStart owner,ExecutorService storage)throws java.io.IOException{
                    scores.set(StockScoreboardCommands.open(owner));return actual.open(owner,storage);
                }
                public Optional<StockScoreboardCommands> passiveScoreboard(){return Optional.ofNullable(scores.get());}
            };
            var current=new WireServer.Status(2,0,"passive score fixture");
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
                var service=Executors.newSingleThreadExecutor()){
                var addr=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                        (name,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(name)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(current,0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                                Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        observer,factory,out,null,new PreparedCohortService.RescueOptions(logs,32L<<20)));
                try(var sa=new Socket();var sb=new Socket()){
                    var a=join(sa,addr,A);
                    int bodies=expect(a,A);
                    var b=join(sb,addr,B);
                    SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                    bodies+=expect(a,B);bodies+=expect(b,B);
                    eq(bodies,18);
                    long until=tick.get()+5;
                    SavedWorldTcpAdmissionTest.until(()->tick.get()>=until);
                    StockStorageLootJournalWitness.verifyKey(logs,file,KEY,2);
                    stop.set(true);drain(a);drain(b);
                }finally{
                    stop.set(true);var result=drive.get(40,TimeUnit.SECONDS);
                    eq(result.exits().size(),2);
                    eq(result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),true);
                }
            }
            try(var owner=SavedWorldStart.open(world)){
                for(var actor:List.of(A,B)){
                    for(SetScore s:expected(actor))eq(owner.scoreReader().score(actor.name(),s.objective()),OptionalInt.of(s.score()));
                    eq(owner.scoreReader().score(actor.name(),"hpHidden"),OptionalInt.of(actor.equals(A)?19:20));
                    eq(owner.scoreReader().score(actor.name(),"armor"),OptionalInt.of(actor.equals(A)?20:4));
                }
            }
            System.out.println("actual two ticketed equipped peer turns: 18 exact passive score bodies incl armor and shared audience, two exact physical cuts, no repeats, hidden scores and cold reopen");
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
