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
    enum Scene { BORDER, DIRECT, TEAM, RETIRED;
        boolean direct(){return this!=BORDER;}
        boolean credited(){return this==DIRECT||this==TEAM;}
        boolean colored(){return this==TEAM||this==RETIRED;}
    }
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var map=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(map);
    }
    private static void eq(Object x,Object y){if(!Objects.equals(x,y))throw new AssertionError(x+" != "+y);}
    private static CompoundTag team(String name,String color,LoginPackets.Profile member,String prefix){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Name",str(name));fields.put("DisplayName",str(name));fields.put("Players",new ListTag(8,List.of(str(member.name()))));
        fields.put("MemberNamePrefix",str(prefix));fields.put("MemberNameSuffix",str("!"));
        if(color!=null)fields.put("TeamColor",str(color));
        return new CompoundTag(fields);
    }
    private static CompoundTag hashRow(Object... pairs){
        var fields=new HashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);
        return new CompoundTag(fields);
    }
    private static Tag teamDisplay(LoginPackets.Profile member,String color,String prefix){
        UUID u=member.id();long high=u.getMostSignificantBits(),low=u.getLeastSignificantBits();
        return hashRow("text",str(""),"extra",new ListTag(8,List.of(str(prefix),str(member.name()),str("!"))),
                "color",str(color),"click_event",hashRow("action",str("suggest_command"),"command",str("/tell "+member.name()+" ")),
                "hover_event",hashRow("action",str("show_entity"),"id",str("minecraft:player"),
                        "uuid",new IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low}),"name",str(member.name())),
                "insertion",str(member.name()));
    }
    private static CompoundTag board(Scene scene){
        var objectives=new ArrayList<Tag>();
        for(String name:List.of("first","hidden","new"))objectives.add(row("Name",str(name),"CriteriaName",str("deathCount"),"DisplayName",str(name)));
        var displays=new LinkedHashMap<String,Tag>();
        displays.put("sidebar",str("first"));displays.put("list",str("new"));
        if(scene.direct()){
            objectives.add(row("Name",str("total"),"CriteriaName",str("totalKillCount"),"DisplayName",str("total")));
            objectives.add(row("Name",str("totalHidden"),"CriteriaName",str("totalKillCount"),"DisplayName",str("totalHidden")));
            objectives.add(row("Name",str("player"),"CriteriaName",str("playerKillCount"),"DisplayName",str("player")));
            objectives.add(row("Name",str("teamRed"),"CriteriaName",str("teamkill.red"),"DisplayName",str("teamRed"),
                    "display_auto_update",new ByteTag((byte)1)));
            objectives.add(row("Name",str("teamHidden"),"CriteriaName",str("teamkill.red"),"DisplayName",str("teamHidden")));
            objectives.add(row("Name",str("victimBlue"),"CriteriaName",str("killedByTeam.blue"),"DisplayName",str("victimBlue"),
                    "display_auto_update",new ByteTag((byte)1)));
            objectives.add(row("Name",str("wrongTeam"),"CriteriaName",str("teamkill.blue"),"DisplayName",str("wrongTeam")));
            objectives.add(row("Name",str("wrongVictim"),"CriteriaName",str("killedByTeam.red"),"DisplayName",str("wrongVictim")));
            displays.put("sidebar.team.red",str("total"));displays.put("sidebar.team.blue",str("player"));
            displays.put("sidebar.team.green",str("teamRed"));displays.put("sidebar.team.yellow",str("victimBlue"));
            displays.put("sidebar.team.white",str("wrongTeam"));displays.put("sidebar.team.black",str("wrongVictim"));
        }
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Objectives",new ListTag(10,objectives));
        fields.put("PlayerScores",new ListTag(10,List.of(
                row("Name",str(A.name()),"Objective",str("first"),"Score",new IntTag(Integer.MAX_VALUE)),
                row("Name",str(A.name()),"Objective",str("hidden"),"Score",new IntTag(5)))));
        fields.put("DisplaySlots",new CompoundTag(displays));
        if(scene.direct())fields.put("Teams",new ListTag(10,List.of(
                team("reds",scene.colored()?"red":null,A,"[R] "),team("blues",scene.colored()?"blue":null,B,"[B] "))));
        return new CompoundTag(fields);
    }
    private static List<SetScore> expected(Scene scene){
        var out=new ArrayList<>(List.of(new SetScore(A.name(),"first",Integer.MIN_VALUE,Optional.empty(),Optional.empty()),
                new SetScore(A.name(),"new",1,Optional.empty(),Optional.empty())));
        if(scene.credited()){
            out.add(new SetScore(B.name(),"total",1,Optional.empty(),Optional.empty()));
            out.add(new SetScore(B.name(),"player",1,Optional.empty(),Optional.empty()));
        }
        if(scene==Scene.TEAM){
            out.add(new SetScore(B.name(),"teamRed",1,Optional.of(teamDisplay(B,"blue","[B] ")),Optional.empty()));
            out.add(new SetScore(A.name(),"victimBlue",1,Optional.of(teamDisplay(A,"red","[R] ")),Optional.empty()));
        }
        return out;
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
    private static void expect(Peer peer,boolean skipOld,Scene scene)throws Exception{
        var expected=expected(scene);int found=0;
        for(int i=0;i<2048&&found<expected.size();i++){
            byte[] raw=peer.scores.pollFirst();
            if(raw==null){raw=peer.client.read();if(!name(raw).equals("set_score"))continue;}
            var score=(SetScore)PlayScoreboardPackets.decode(raw);
            if(skipOld&&score.holder().equals(A.name())&&score.objective().equals("first")&&score.score()==Integer.MAX_VALUE)continue;
            eq(score,expected.get(found));eq(Arrays.equals(raw,expected.get(found).encode()),true);found++;
        }
        eq(found,expected.size());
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
    private static void play(Path assets,Path world,Path logs,boolean live,Scene scene)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var strike=new AtomicBoolean();var retired=new AtomicBoolean();
        var lethalObserved=new CountDownLatch(1);var retireNow=new CountDownLatch(1);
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
            public boolean allowPlayer(UUID id){return !retired.get()||!id.equals(B.id());}
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> players)throws java.io.IOException{
                playing.set(players);tick.set(now);
                if(live&&scene==Scene.RETIRED&&lethalObserved.getCount()!=0&&players.stream().anyMatch(
                        p->p.id().equals(A.id())&&p.health()<=0)){
                    lethalObserved.countDown();
                    try{if(!retireNow.await(8,TimeUnit.SECONDS))throw new java.io.IOException("retirement fixture deadline");}
                    catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new java.io.IOException(interrupted);}
                }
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
                    SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                    if(scene.direct()){
                        long ready=tick.get()+12;
                        SavedWorldTcpAdmissionTest.until(()->tick.get()>=ready&&playing.get().size()==2
                                &&playing.get().stream().allMatch(p->p.motion().loaded()&&!p.motion().awaitingTeleport()));
                        int victim=playing.get().stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow().entity();
                        b.client.send(new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
                                PacketRegistry.Direction.SERVERBOUND,"attack")).varInt(victim).toByteArray());
                        if(scene==Scene.RETIRED){
                            try{
                                if(!lethalObserved.await(8,TimeUnit.SECONDS))throw new AssertionError("direct lethal receipt not observed");
                                sb.close();retired.set(true);
                            }finally{retireNow.countDown();}
                        }
                    }else strike.set(true);
                    expect(a,true,scene);if(scene!=Scene.RETIRED)expect(b,true,scene);
                    StockStorageLootJournalWitness.verifyKey(logs,world.resolve(KEY),KEY,scene.credited()?2:1);
                }else expect(a,false,scene); // native join snapshot, not a new death/kill
                long until=tick.get()+5;SavedWorldTcpAdmissionTest.until(()->tick.get()>=until);
                stop.set(true);drain(a);if(b!=null&&scene!=Scene.RETIRED)drain(b);
            }catch(Throwable failure){failure.printStackTrace();throw failure;}
            finally{
                stop.set(true);retireNow.countDown();var result=drive.get(40,TimeUnit.SECONDS);
                eq(result.exits().size(),live?2:1);
                if(!result.exits().stream().filter(e->scene!=Scene.RETIRED||!e.player().equals(Optional.of(B.id())))
                        .allMatch(e->e.saved()&&e.failure().isEmpty()))
                    throw new AssertionError("peer exits live="+live+": "+result.exits());
            }
        }
    }
    public static void main(String[] args)throws Exception{run(Scene.BORDER);}
    static void run(Scene scene)throws Exception{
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
                        new SavedPlayerPosition.Position(spawn.x()+.5+(p.equals(A)?scene.direct()?1.5:8:0),spawn.y(),spawn.z()+.5),
                        new SavedPlayerPosition.Rotation(0,0)));
            }
            Path file=world.resolve(KEY);WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),board(scene),ignored->{});
            play(assets,world,logs,true,scene);
            byte[] after=Files.readAllBytes(file);
            var loaded=saves.load(A.id()).orElseThrow().data();
            eq(loaded.children().get("Health"),new FloatTag(0));
            try(var owner=SavedWorldStart.open(world)){
                eq(owner.scoreReader().score(A.name(),"first"),OptionalInt.of(Integer.MIN_VALUE));
                eq(owner.scoreReader().score(A.name(),"hidden"),OptionalInt.of(6));
                eq(owner.scoreReader().score(A.name(),"new"),OptionalInt.of(1));
                eq(owner.scoreReader().score(B.name(),"first"),OptionalInt.empty());
                eq(owner.scoreReader().score(B.name(),"total"),scene.credited()?OptionalInt.of(1):OptionalInt.empty());
                eq(owner.scoreReader().score(B.name(),"totalHidden"),scene.credited()?OptionalInt.of(1):OptionalInt.empty());
                eq(owner.scoreReader().score(B.name(),"player"),scene.credited()?OptionalInt.of(1):OptionalInt.empty());
                var colored=scene==Scene.TEAM?OptionalInt.of(1):OptionalInt.empty();
                eq(owner.scoreReader().score(B.name(),"teamRed"),colored);
                eq(owner.scoreReader().score(B.name(),"teamHidden"),colored);
                eq(owner.scoreReader().score(A.name(),"victimBlue"),colored);
                eq(owner.scoreReader().score(B.name(),"wrongTeam"),OptionalInt.empty());
                eq(owner.scoreReader().score(A.name(),"wrongVictim"),OptionalInt.empty());
                eq(owner.scoreReader().score(A.name(),"teamRed"),OptionalInt.empty());
                eq(owner.scoreReader().score(B.name(),"victimBlue"),OptionalInt.empty());
            }
            // The actual dead NBT is retained. Put its fixture pose at the
            // known safe spawn for cold admission; health/death state unchanged.
            saves.save(A.id(),PlayerSaveFiles.withPose(loaded,"minecraft:overworld",
                    new SavedPlayerPosition.Position(spawn.x()+.5,spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            play(assets,world,Files.createDirectory(temp.resolve("cold-rescue")),false,scene);
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            System.out.println("actual ordinary "+scene+": "+(scene==Scene.TEAM?12:scene.credited()?8:scene==Scene.RETIRED?2:4)
                    +" exact live tracked bodies in source order, "+(scene.credited()?2:1)
                    +" durable scoreboard cuts, hidden constraints and cold saved-dead rejoin unchanged");
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
