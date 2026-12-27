package calcite.world;

import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static calcite.wire.ConfigurationPackets.ChatVisibility.*;

public final class StockShutdownLeaveTcpTest {
    private static final UUID SERVER=new UUID(810,42);
    private static final LoginPackets.Profile A=profile(1,"Alex"),B=profile(2,"Steve"),
            C=profile(3,"Hidden"),D=profile(4,"Later");
    private static final List<LoginPackets.Profile> PROFILES=List.of(A,B,C,D);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static LoginPackets.Profile profile(int i,String name){return new LoginPackets.Profile(new UUID(810,i),name,List.of());}

    public static void main(String[] args)throws Exception{
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        Path root=Files.createTempDirectory("calcite-stop-leave");
        try{
            SavedWorldStartTest.setUp(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:PROFILES)saves.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("fixture",str(p.name()))),
                    "minecraft:overworld",new SavedPlayerPosition.Position(START.x(),START.y(),START.z()),
                    new SavedPlayerPosition.Rotation(0,0)));
            run(root,PinnedVanillaRegistrySnapshot.load(Path.of(export)));
            for(int i=0;i<PROFILES.size();i++){
                var p=PROFILES.get(i);
                var saved=saves.load(p.id()).orElseThrow();
                eq(saved.from(),PlayerSaveFiles.From.CURRENT);
                eq(saved.data().children().get("fixture"),str(p.name()));
                eq(SavedPlayerPosition.read(saved.data()).rotation(),Optional.of(new SavedPlayerPosition.Rotation(10+i,0)));
                check(Files.exists(root.resolve("players/data/"+p.id()+".dat_old")),"missing independent save backup");
            }
            try(var reopened=SavedWorldStart.open(root)){eq(reopened.metadata().name(),"Earlier world");}
            System.out.println("CAL-3107: four encrypted clients, reverse admission/join order, zero/one/zero/three leaves before terminal, hidden sender still announced, decorated team name and four drained saves");
        }finally{
            try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var stop=new AtomicBoolean();
        var stopEntered=new CountDownLatch(1);
        var releaseStop=new CountDownLatch(1);
        var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var rate=new TickRate();
        var tab=new PlayRecipePackets.BookTab(false,false);
        var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),
                new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var view=new PreparedJoinPresentation.OwnerView(new WireServer.Status(4,0,"Stopping"),0,2,0,
                rate.snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),
                new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                        PlayLevelInfoPackets.Stack.empty()));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,4,2000,Duration.ofSeconds(5));
        var scoreboard=new CompoundTag(Map.of("Teams",new ListTag(10,List.of(new CompoundTag(Map.of(
                "Name",str("red"),"Players",new ListTag(8,List.of(str(B.name()))),
                "MemberNamePrefix",str("[R] "), "MemberNameSuffix",str("!"),"TeamColor",str("red")))))));
        var observer=new PreparedCohortService.AfterTick(){
            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){playing.set(players);return !stop.get();}
            public void stopped()throws java.io.IOException{
                stopEntered.countDown();
                try{if(!releaseStop.await(10,TimeUnit.SECONDS))throw new java.io.IOException("shutdown fixture wait");}
                catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new java.io.IOException(stopped);}
            }
            public StockSignedMessageCommands.Names shutdownNames(List<PreparedCohortService.Player> players){
                eq(players.stream().map(PreparedCohortService.Player::id).toList(),List.of(B.id(),A.id(),C.id(),D.id()));
                return StockChatNames.context(scoreboard,players,p->Optional.empty());
            }
        };
        // The actual plugin callback wrapper must retain the owner's names projection.
        var callbacks=new calcite.plugin.CalciteV1CohortRuntime(List.of(),root.resolve("plugins"),observer);
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,15000,4);
                var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.run(listener,root,registry,
                    (name,digest,ip)->PROFILES.stream().filter(p->p.name().equals(name)).findFirst(),
                    policy,(ack,placed)->view,callbacks));
            try(var sa=new Socket();var sb=new Socket();var sc=new Socket();var sd=new Socket()){
                // Alex is accepted first but delays the configuration acknowledgement.
                var a=configure(sa,address,A);
                var b=configure(sb,address,B);
                int be=finish(b);
                SavedWorldTcpAdmissionTest.until(()->playing.get().stream().anyMatch(p->p.id().equals(B.id())));
                int ae=finish(a);
                var c=configure(sc,address,C);int ce=finish(c);
                var d=configure(sd,address,D);int de=finish(d);
                check(be<ae&&ae<ce&&ce<de,"entity ids are not the actual commit order");
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==4);
                setVisibility(c,HIDDEN,10);
                setVisibility(d,SYSTEM,11);
                for(int i=0;i<4;i++){
                    var client=List.of(a,b,c,d).get(i);
                    SavedWorldTcpAdmissionTest.move(client,START,10+i,0);
                }
                SavedWorldTcpAdmissionTest.until(()->playing.get().size()==4&&playing.get().stream().allMatch(
                        p->p.motion().facing().yaw()==10+((int)p.id().getLeastSignificantBits()-1)));
                stop.set(true);
                check(stopEntered.await(10,TimeUnit.SECONDS),"actual closing callback did not enter");
                check(policy.shutdownStatus().waitingForDetails().equals("server-stopping callbacks (4 connections closing)"),
                        policy.shutdownStatus().waitingForDetails());
                check(!drive.isDone(),"completed while all four encrypted peers still closing");
                releaseStop.countDown();
                expectFarewell(b,List.of());
                expectFarewell(a,List.of(B));
                expectFarewell(c,List.of());
                expectFarewell(d,List.of(B,A,C));
                var result=drive.get(15,TimeUnit.SECONDS);
                eq(result.exits().size(),4);
                check(result.exits().stream().allMatch(exit->exit.saved()&&exit.failure().isEmpty()),"unhealthy stop: "+result.exits());
                eq(policy.shutdownStatus().waitingForDetails(),"nothing");
            }finally{
                stop.set(true);releaseStop.countDown();
                drive.get(20,TimeUnit.SECONDS);
            }
        }
    }

    private static SavedWorldTcpAdmissionTest.Client configure(Socket socket,InetSocketAddress address,
            LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(12000);
        var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(profile,address.getPort(),profile.id(),SERVER,true);
        check(Arrays.equals(client.read(),ConfigurationPackets.finish()),"configuration finish");
        return client;
    }

    private static int finish(SavedWorldTcpAdmissionTest.Client client)throws Exception{
        client.send(ConfigurationPackets.acceptedFinish());
        int entity=-1;
        for(int i=0;i<256;i++){
            byte[] packet=client.read();
            switch(name(packet)){
                case "login"->entity=PlayJoinPackets.readLogin(packet).entityId();
                case "player_position"->{
                    SavedWorldTcpAdmissionTest.ack(client,PlayJoinBootstrap.readPosition(packet));
                    client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                }
                case "chunk_batch_finished"->{
                    client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(entity<1)throw new AssertionError("no login");
                    return entity;
                }
                default->{}
            }
        }
        throw new AssertionError("no chunk batch");
    }

    private static void setVisibility(SavedWorldTcpAdmissionTest.Client client,ConfigurationPackets.ChatVisibility visibility,int id)throws Exception{
        var d=ConfigurationPackets.ClientInformation.defaults();
        client.send(PlayClientInformationPacket.write(new ConfigurationPackets.ClientInformation(d.language(),d.viewDistance(),visibility,
                d.chatColors(),d.modelCustomisation(),d.mainHand(),d.textFiltering(),d.allowsListing(),d.particleStatus())));
        client.send(new PlayCommandSuggestions.Request(id,"/trigger ").encode());
        for(int i=0;i<256;i++) {
            var packet=client.read();
            if(name(packet).equals("command_suggestions")){var r=new PacketReader(packet);r.varInt();if(r.varInt()==id)return;}
        }
        throw new AssertionError("chat option fence not received");
    }

    private static void expectFarewell(SavedWorldTcpAdmissionTest.Client client,List<LoginPackets.Profile> leaving)throws Exception {
        var messages=new ArrayList<CompoundTag>();
        boolean farewell=false;
        for(int i=0;i<512;i++){
            var packet=client.next();
            if(packet==null)break;
            check(!farewell,"packet after shutdown");
            if(name(packet).equals("disconnect")){
                eq(ConnectionPackets.readDisconnect(MinecraftProtocol.State.PLAY,packet),
                        new CompoundTag(Map.of("translate",str("multiplayer.disconnect.server_shutdown"))));
                farewell=true;
            }else if(name(packet).equals("system_chat")){
                var message=PlayChatPresentation.decodeSystem(packet);
                check(!message.overlay(),"leave overlay");
                var content=(CompoundTag)message.content();
                eq(content.children().get("translate"),str("multiplayer.player.left"));
                eq(content.children().get("color"),str("yellow"));
                var args=(ListTag)content.children().get("with");
                eq(args.elements().size(),1);
                messages.add((CompoundTag)args.elements().getFirst());
            }
        }
        check(farewell,"no shutdown farewell");
        eq(messages.size(),leaving.size());
        for(int i=0;i<messages.size();i++){
            var profile=leaving.get(i);var fields=messages.get(i).children();
            eq(fields.get("insertion"),str(profile.name()));
            eq(fields.get("click_event"),new CompoundTag(Map.of("action",str("suggest_command"),"command",str("/tell "+profile.name()+" "))));
            var hover=((CompoundTag)fields.get("hover_event")).children();
            eq(hover.get("action"),str("show_entity"));
            eq(hover.get("id"),str("minecraft:player"));
            eq(hover.get("uuid"),new IntArrayTag(new int[]{0,810,0,(int)profile.id().getLeastSignificantBits()}));
            eq(hover.get("name"),str(profile.name()));
            if(profile.equals(B)){
                eq(fields.get("color"),str("red"));
                var extra=(ListTag)fields.get("extra");
                eq(extra.elements().stream().map(t->((CompoundTag)t).children().get("text")).toList(),
                        List.of(str("[R] "),str("Steve"),str("!")));
            }else eq(fields.get("text"),str(profile.name()));
        }
    }

    private static String name(byte[] packet)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());}
    private static StringTag str(String text){return new StringTag(text);}
    private static void eq(Object a,Object b){SavedWorldTcpAdmissionTest.equal(a,b);}
    private static void check(boolean condition,String msg){SavedWorldTcpAdmissionTest.require(condition,msg);}
}
