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

/** Native locator team RGB fallback and explicit icon precedence on actual ticketed Play sockets. */
public final class StockLocatorTeamTcpTest {
    private static final UUID SERVER=new UUID(815,40);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(815,1),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(815,2),"Steve",List.of());
    private static final CompoundTag OWN_BLACK=new CompoundTag(Map.of("style",str("minecraft:default"),"color",new IntTag(0)));
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured),root=Files.createTempDirectory("calcite-locator-colors");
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
            exercise(world,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")),scores);
            var savedA=saves.load(A.id()).orElseThrow().data();var savedB=saves.load(B.id()).orElseThrow().data();
            check(!savedA.children().containsKey("locator_bar_icon"),"team fallback was persisted as own icon");
            eq(savedB.children().get("locator_bar_icon"),OWN_BLACK);
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("locator team RGB: actual encrypted ticketed Play, saved black team becomes gray, explicit black wins, dynamic recolor sends TRACK only, own icon saves unchanged");
    }
    private static CompoundTag team(String color,String member){
        return new CompoundTag(Map.of("Name",str(color),"TeamColor",str(color),"Players",new ListTag(8,List.of(str(member)))));
    }
    private static void exercise(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,StockScoreboardCommands scores)throws Exception{
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var recolor=new AtomicInteger(-2);
        var observer=new PreparedCohortService.AfterTick(){
            public int locatorTeamColor(String profile){
                int changed=recolor.get();return profile.equals(A.name())&&changed>=-1?changed:scores.locatorTeamColor(profile);
            }
            public void worldOpened(PreparedCohortService.TicketedWorld owner){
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
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    callbacks,factory,out));
            try(var sa=new Socket();var sb=new Socket()){
                var a=join(sa,addr,A);var b=join(sb,addr,B);
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==2);
                expect(a,B.id(),0);expect(b,A.id(),0x303030);
                // Simulates an owner-supplied team-color snapshot change, not a /team command.
                recolor.set(0x55ffff);expect(b,A.id(),0x55ffff);
                recolor.set(-1);expect(b,A.id(),-1);
                stop.set(true);drain(a);drain(b);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy exits: "+result.exits());}
        }
    }
    private record Peer(SavedWorldTcpAdmissionTest.Client client,ArrayDeque<Waypoint> early){}
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        var early=new ArrayDeque<Waypoint>();
        for(int i=0;i<512;i++){
            byte[] p=c.read();switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "waypoint"->early.add(PlayWaypointPackets.read(p));
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return new Peer(c,early);}
                default->{}
            }
        }
        throw new AssertionError("no initial chunk batch");
    }
    private static void expect(Peer peer,UUID source,int color)throws Exception{
        for(int i=0;i<512;i++){
            Waypoint w=peer.early().poll();
            if(w==null){var p=peer.client().read();if(!name(p).equals("waypoint"))continue;w=PlayWaypointPackets.read(p);}
            if(!w.source().equals(source))continue;
            eq(w.operation(),Operation.TRACK);
            eq(w.icon().rgb(),color<0?OptionalInt.empty():OptionalInt.of(color));return;
        }
        throw new AssertionError("missing colored locator packet");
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
