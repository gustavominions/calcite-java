package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayWaypointPackets.*;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

/** Native explicit player waypoint icon updates, retrack and persistence on actual ticketed Play sockets. */
public final class StockWaypointModifyTcpTest {
    private static final UUID SERVER=new UUID(815,41);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(815,1),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(815,2),"Steve",List.of());
    private static final CompoundTag OWN_BLACK=new CompoundTag(Map.of("style",str("minecraft:default"),"color",new IntTag(0)));
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured),root=Files.createTempDirectory("calcite-waypoint-modify");
        try{
            Path world=root.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            var spawn=LevelDatFile.readCurrent(world).spawn().pos();
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            int i=0;
            for(var p:List.of(A,B)){
                var fields=p.equals(B)?Map.<String,Tag>of("locator_bar_icon",OWN_BLACK):Map.<String,Tag>of();
                saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(fields),"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+i++,spawn.y(),spawn.z()+.5),
                        new SavedPlayerPosition.Rotation(0,0)));
            }
            var teams=new ListTag(10,List.of(team("black",A.name()),team("red",B.name()),team("reset","Nobody")));
            var envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                    "data",new CompoundTag(Map.of("Teams",teams))));
            try(var out=new GZIPOutputStream(Files.newOutputStream(world.resolve("data/minecraft/scoreboard.dat")))){
                out.write(NbtCodec.writeNamed(new Named("",envelope)));
            }
            var scores=StockScoreboardCommands.open(world);
            eq(scores.locatorTeamColor(A.name()),0x303030);eq(scores.locatorTeamColor(B.name()),0xff5555);
            eq(scores.locatorTeamColor("Nobody"),-1);eq(scores.locatorTeamColor("alex"),-1);
            exercise(world,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")),scores,saves);
            var savedA=saves.load(A.id()).orElseThrow().data();var savedB=saves.load(B.id()).orElseThrow().data();
            check(!savedA.children().containsKey("locator_bar_icon"),"team fallback was persisted as own icon");
            eq(savedB.children().get("locator_bar_icon"),new CompoundTag(Map.of("style",str("minecraft:bowtie"),"color",new IntTag(0xff00ff88))));
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("waypoint modify: encrypted stock Play, 10 exact UNTRACK/TRACK pairs, operator gate, saved ARGB checkpoint and persisted default removal");
    }
    private static CompoundTag team(String color,String member){
        return new CompoundTag(Map.of("Name",str(color),"TeamColor",str(color),"Players",new ListTag(8,List.of(str(member)))));
    }
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,StockScoreboardCommands scores,PlayerSaveFiles saves)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var actualWorld=new AtomicReference<PreparedCohortService.TicketedWorld>();
        var observer=new PreparedCohortService.AfterTick(){
            public int locatorTeamColor(String profile){return scores.locatorTeamColor(profile);}
            public int operatorLevel(UUID id){return id.equals(A.id())?2:0;}
            public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,
                    List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws java.io.IOException{
                var reply=StockWaypointCommand.execute(command,operatorLevel(player.id()),true,player,players,access);
                if(reply.isPresent()&&command.endsWith("hex 0f8"))actualWorld.get().bringAutosaveForward(1);
                return reply;
            }
            public void worldOpened(PreparedCohortService.TicketedWorld owner){
                actualWorld.set(owner);
                var commands=new StockFunctionCommands();
                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                        (cmd,permission)->{throw new AssertionError("fixture invoked "+cmd);}));
            }
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
        };
        // Exercise the ordinary plugin wrapper forwarding to the real scoreboard too.
        var callbacks=new calcite.plugin.CalciteV1CohortRuntime(List.of(),world.resolve("plugins"),observer);
        var current=new WireServer.Status(2,0,"Locator team colors");var out=new LiveBlockPublications();
        var factory=LocatorStockWorldFixture.factory(assets,registry,out,rate);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var addr=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,observer.operatorLevel(ack.profile().id()),2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    callbacks,factory,out));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,addr,A);var b=join(sb,addr,B);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                expect(a,B.id(),"minecraft:default",0);expect(b,A.id(),"minecraft:default",0x303030);
                check(calcite.plugin.CalciteV1Commands.roots(a.tree()).contains("waypoint"),"operator waypoint tree missing");
                check(!calcite.plugin.CalciteV1Commands.roots(b.tree()).contains("waypoint"),"ordinary player received waypoint tree");
                send(b,"waypoint modify @s color red");reply(b,"command.unknown.command");
                send(a,"waypoint modify Steve style set minecraft:bowtie");
                retrack(a,B.id(),"minecraft:bowtie",0);reply(a,"commands.waypoint.modify.style");
                send(a,"waypoint modify Steve color hex 0f8");
                retrack(a,B.id(),"minecraft:bowtie",0x00ff88);reply(a,"commands.waypoint.modify.color");
                // The actual storage checkpoint must already carry ARGB before either socket closes.
                SavedWorldTcpAdmissionTest.until(()->{
                    try{return saves.load(B.id()).orElseThrow().data().children().get("locator_bar_icon")
                            .equals(new CompoundTag(Map.of("style",str("minecraft:bowtie"),"color",new IntTag(0xff00ff88))));}
                    catch(java.io.IOException unavailable){return false;}
                });
                send(a,"waypoint modify Steve color hex 0f8");
                retrack(a,B.id(),"minecraft:bowtie",0x00ff88);reply(a,"commands.waypoint.modify.color");
                send(a,"waypoint modify @s color white");
                retrack(b,A.id(),"minecraft:default",0xffffff);reply(a,"commands.waypoint.modify.color");
                send(a,"waypoint modify @s style set minecraft:bowtie");
                retrack(b,A.id(),"minecraft:bowtie",0xffffff);reply(a,"commands.waypoint.modify.style");
                send(a,"waypoint modify @s color reset");
                retrack(b,A.id(),"minecraft:bowtie",0x303030);reply(a,"commands.waypoint.modify.color.reset");
                // Two mutations arrive before a tick barrier: both native retracks must be delivered.
                send(a,"waypoint modify @s style reset");send(a,"waypoint modify @s style reset");
                retrack(b,A.id(),"minecraft:default",0x303030);retrack(b,A.id(),"minecraft:default",0x303030);
                reply(a,"commands.waypoint.modify.style");reply(a,"commands.waypoint.modify.style");
                send(a,"waypoint modify Steve color black");
                retrack(a,B.id(),"minecraft:bowtie",0);reply(a,"commands.waypoint.modify.color");
                send(a,"waypoint modify Steve color hex 0f8");
                retrack(a,B.id(),"minecraft:bowtie",0x00ff88);reply(a,"commands.waypoint.modify.color");
                stop.set(true);drain(a);drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy exits: "+result.exits());}
        }
    }
    private record Peer(SavedWorldTcpAdmissionTest.Client client,ArrayDeque<Waypoint> early,CommandTreePacket.Tree tree){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        var early=new ArrayDeque<Waypoint>();CommandTreePacket.Tree tree=null;
        for(int i=0;i<512;i++){
            byte[] p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "waypoint"->early.add(PlayWaypointPackets.read(p));
                case "commands"->tree=CommandTreePacket.read(p);
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return new Peer(c,early,Objects.requireNonNull(tree));}
                default->{}
            }
        }
        throw new AssertionError("no initial chunk batch");
    }
    private static void send(Peer peer,String command)throws Exception{
        peer.client().send(PlayChatPackets.writeInbound(new PlayChatPackets.Command(command)));
    }
    private static void reply(Peer peer,String key)throws Exception{
        for(int i=0;i<512;i++){
            var p=peer.client().read();if(!name(p).equals("system_chat"))continue;
            var message=PlayChatPresentation.decodeSystem(p).content();
            check(message instanceof CompoundTag c&&str(key).equals(c.children().get("translate")),"unexpected feedback "+message);
            return;
        }
        throw new AssertionError("missing command feedback "+key);
    }
    private static Waypoint take(Peer peer,UUID source)throws Exception{
        for(int i=0;i<512;i++){
            Waypoint w=peer.early().poll();
            if(w==null){var p=peer.client().read();if(!name(p).equals("waypoint"))continue;w=PlayWaypointPackets.read(p);}
            if(w.source().equals(source))return w;
        }
        throw new AssertionError("missing waypoint");
    }
    private static void retrack(Peer peer,UUID source,String style,int color)throws Exception{
        eq(take(peer,source),Waypoint.untrack(source));expect(peer,source,style,color);
    }
    private static void expect(Peer peer,UUID source,String style,int color)throws Exception{
        var w=take(peer,source);eq(w.operation(),Operation.TRACK);eq(w.icon().style(),style);
        eq(w.icon().rgb(),color<0?OptionalInt.empty():OptionalInt.of(color));
    }
    private static void drain(Peer peer)throws Exception{
        for(int i=0;i<512;i++){var p=peer.client().next();if(p==null)return;}
        throw new AssertionError("server did not drain");
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static StringTag str(String s){return new StringTag(s);}
    private static void eq(Object a,Object b){SavedWorldTcpAdmissionTest.equal(a,b);}
    private static void check(boolean c,String m){SavedWorldTcpAdmissionTest.require(c,m);}
}
