package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.ConfigSpawnBridge;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.SavedRealmTransferTest.*;
import static calcite.world.SavedRealmTransferTest.Subject;

public final class ConcurrentSavedRealmTransferTest {
    private static final String DEEP="fixture:deep", OVERWORLD="minecraft:overworld";
    private static final Subject A=new Subject(new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of()),551,
            DEEP,OVERWORLD,new BlockPos(-1,64,-1),new BlockPos(8,64,8),new AuthoritativeMovement.Angles(32,10),true);
    private static final Subject B=new Subject(new LoginPackets.Profile(new UUID(501,73),"SecondPlayer",List.of()),571,
            OVERWORLD,DEEP,new BlockPos(8,64,8),new BlockPos(-1,64,-1),new AuthoritativeMovement.Angles(-31,-9),false);
    private static final UUID CLAIMED=new UUID(200,999);
    private static final Vec3 AFTER_A=new Vec3(8.5,64,8.65), AFTER_B=new Vec3(-.5,64,-.35);

    private static final class Peer {
        final Subject who;
        final UUID session;
        final Owner owner;
        final ConfigSpawnBridge bridge;
        final BoundedPlayTranscript play;
        final AtomicInteger authenticates=new AtomicInteger();
        final LoginConfigurationSession login;
        final SavedWorldStart world;
        Peer(Subject who,SavedWorldStart world,PinnedVanillaRegistrySnapshot registry)throws IOException{
            this.who=who;this.world=world;session=new UUID(975,who.entity());
            owner=new Owner(world,registry,who);bridge=new ConfigSpawnBridge(owner,1,Duration.ofSeconds(8));
            play=new BoundedPlayTranscript(owner,24,4,Duration.ofSeconds(4));
            login=new LoginConfigurationSession((name,digest,peer)->{
                require(name.equals(who.profile().name())&&peer.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"fixture verifier identity");
                authenticates.incrementAndGet();return Optional.of(who.profile());
            },world.configuration(registry,"parallel-saved-realm-fixture"),session,32,true);
        }
        Result accept(ServerSocket listener,ExecutorService disk)throws Exception{
            try(var socket=listener.accept()){
                socket.setSoTimeout(12000);
                var in=socket.getInputStream();
                equal(MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in)).intent(),MinecraftProtocol.Intent.LOGIN);
                return login.runWithPlayConversation(in,socket.getOutputStream(),socket.getInetAddress(),auth->{
                    try{owner.ready.set(disk.submit(()->new Ready(world.prepare(auth),world.prepareLanding(auth,who.from(),who.sourceFeet()),
                            world.prepareLanding(auth,who.to(),who.targetFeet()))).get(10,TimeUnit.SECONDS));}
                    catch(ExecutionException e){throw new IOException("parallel saved realm not ready",e.getCause());}
                    catch(TimeoutException e){throw new IOException("parallel realm preparation timed out",e);}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
                    var token=bridge.prepare(auth);
                    return new LoginConfigurationSession.PreparedSpawn(){
                        public PlayJoinBootstrap.Bootstrap admit(Result options)throws IOException{return token.admit(options);}
                        public Optional<PlayPreChunkJoin> preChunkTail(Result options){equal(options.profile(),who.profile());return Optional.of(owner.tail);}
                        public void close()throws IOException{token.close();}
                    };
                },(result,channel)->play.run(result,new BoundedPlayTranscript.PacketChannel(){
                    public byte[] receive()throws IOException{return channel.receive();}
                    public void send(byte[] body)throws IOException{channel.send(body);}
                    public void stopReading()throws IOException{if(!socket.isInputShutdown())socket.shutdownInput();}
                }));
            }
        }
    }

    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Concurrent saved realm fixture skipped: requires the verified local registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        Path root=Files.createTempDirectory("calcite-parallel-realms");
        try{
            SavedWorldStartTest.setUp(root);plantWall(root);
            var save=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var b=B.origin();
            save.save(B.profile().id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("SelectedItemSlot",new IntTag(2),
                    "playerGameType",new IntTag(1),"PortalCooldown",new IntTag(17))),OVERWORLD,
                    new Position(b.x(),b.y(),b.z()),new Rotation(79,-3)));
            var afterSeed=files(root);
            run(root,registry);
            var after=files(root);
            equal(afterSeed.keySet(),after.keySet());
            for(var kv:afterSeed.entrySet())require(Arrays.equals(kv.getValue(),after.get(kv.getKey())),"saved bytes changed: "+kv.getKey());
            System.out.println("Concurrent saved realm transfers: two opposite encrypted sessions, same owner firing barrier, per-connection target ACK/physics and no save changes");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var group=new AtomicBoolean();var stopping=new AtomicBoolean();
        var dispatched=new AtomicInteger();
        byte[] deep=feed(root,DEEP).read(A.sourceFeet().chunk()).orElseThrow().encode(),
                overworld=feed(root,OVERWORLD).read(B.sourceFeet().chunk()).orElseThrow().encode();
        try(var saved=SavedWorldStart.open(root);var server=new ServerSocket();var sockA=new Socket();var sockB=new Socket();
            var connections=Executors.newVirtualThreadPerTaskExecutor();var disk=Executors.newFixedThreadPool(2);
            var coordinator=Executors.newSingleThreadExecutor()){
            var a=new Peer(A,saved,registry);var b=new Peer(B,saved,registry);
            var peers=List.of(a,b);
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));server.setSoTimeout(10000);
            var owner=coordinator.submit(()->{
                try{
                    while(!stopping.get()){
                        for(var p:peers)p.bridge.tick();
                        if(group.compareAndSet(true,false)){
                            for(var p:peers)p.owner.signal.set(true);
                            for(var p:peers)p.owner.transitions(p.play);
                            require(a.owner.moved.get()&&b.owner.moved.get(),"both transitions on the same coordinator barrier");
                            equal(dispatched.incrementAndGet(),1);
                        }
                        long now=System.nanoTime()/1_000_000;
                        for(var p:peers)p.play.tick(now);
                        Thread.sleep(2);
                    }
                }finally{for(var p:peers){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}}
                return null;
            });
            try{
                var aSocket=connections.submit(()->a.accept(server,disk));
                var cA=start(sockA,server,a,5,9,deep);
                var bSocket=connections.submit(()->b.accept(server,disk));
                var cB=start(sockB,server,b,2,17,overworld);
                waitFor(()->loaded(a)&&loaded(b));
                group.set(true);
                var arrivalA=transfer(cA,A,5,9);
                var arrivalB=transfer(cB,B,2,17);
                waitFor(()->dispatched.get()==1);
                waitFor(()->a.owner.latest.get().awaitingTeleport()&&b.owner.latest.get().awaitingTeleport());

                // Holding A's receipt cannot block B's distinct target view and action queue.
                ack(cB,arrivalB);
                require(verifyBatch(cB,deep)>=1,"B did not get actual Deep terrain");
                move(cB,AFTER_B,-20,-3);
                waitFor(()->b.owner.latest.get().position().equals(AFTER_B));
                require(!b.owner.latest.get().awaitingTeleport()&&!b.owner.latest.get().profile().posture().changingDimension(),"B still waiting on A");
                equal(a.owner.latest.get().position(),A.destination());
                require(a.owner.latest.get().awaitingTeleport()&&a.owner.latest.get().profile().posture().changingDimension(),"B's acknowledgement mutated A");
                move(cA,A.origin(),90,0); // unrelated old-world traffic on A must not collide with either destination
                int before=a.owner.latest.get().tick();
                waitFor(()->a.owner.latest.get().tick()>before+4);
                equal(a.owner.latest.get().facing(),A.arrival());
                equal(b.owner.latest.get().position(),AFTER_B);

                ack(cA,arrivalA);
                require(verifyBatch(cA,overworld)>=1,"A did not get actual Overworld terrain");
                move(cA,AFTER_A,37,9);
                waitFor(()->a.owner.latest.get().position().equals(AFTER_A));
                require(!a.owner.latest.get().awaitingTeleport(),"A did not accept separately");
                equal(b.owner.latest.get().position(),AFTER_B);

                sockA.shutdownOutput();equal(aSocket.get(8,TimeUnit.SECONDS).profile(),A.profile());
                require(b.play.connected()&&b.owner.ended.get()==null,"A's disconnect cleared B");
                cB.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(-24,-1,1)));
                cB.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                waitFor(()->b.owner.latest.get().facing().yaw()==-24);
                sockB.shutdownOutput();equal(bSocket.get(8,TimeUnit.SECONDS).profile(),B.profile());
                equal(a.owner.ended.get().snapshot().position(),AFTER_A);
                equal(b.owner.ended.get().snapshot().position(),AFTER_B);
                for(var p:peers){
                    equal(p.owner.ended.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                    equal(p.authenticates.get(),1);equal(p.owner.allocations.get(),1);equal(p.owner.opens.get(),1);
                    require(!p.play.connected(),"stale connection owner after drain");
                }
            }finally{stopping.set(true);owner.get(8,TimeUnit.SECONDS);}
            equal(a.bridge.pending(),0);equal(b.bridge.pending(),0);
        }
    }

    private static SavedWorldTcpAdmissionTest.Client start(Socket socket,ServerSocket server,Peer p,int held,int portal,byte[] chunk)throws Exception{
        socket.connect(server.getLocalSocketAddress(),5000);socket.setSoTimeout(12000);
        var client=new SavedWorldTcpAdmissionTest.Client(socket);
        client.configure(p.who.profile(),server.getLocalPort(),CLAIMED,p.session);
        require(Arrays.equals(client.read(),ConfigurationPackets.finish()),"existing realm is ready before ACK");
        equal(p.owner.allocations.get(),0);client.send(ConfigurationPackets.acceptedFinish());
        PlayJoinBootstrap.PlayerPosition spawn=null;
        for(String name:SavedWorldTcpAdmissionTest.PLAY_ORDER){
            var body=client.read();equal(packetName(body),name);
            if(name.equals("login")){
                var login=PlayJoinPackets.readLogin(body);equal(login.spawn().dimension(),p.who.from());equal(login.entityId(),p.who.entity());
                equal(login.spawn().portalCooldown(),portal);
            }
            if(name.equals("set_held_slot"))equal(PlayJoinPackets.readHeldSlot(body),held);
            if(name.equals("player_position"))spawn=PlayJoinBootstrap.readPosition(body);
        }
        require(spawn!=null,"source position absent");equal(pos(spawn),p.who.origin());
        equal(verifyBatch(client,chunk),1);
        client.send(PlayWorldPackets.writeBatchAcknowledged(9));
        ack(client,spawn);client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        return client;
    }

    private static PlayJoinBootstrap.PlayerPosition transfer(SavedWorldTcpAdmissionTest.Client c,Subject who,int held,int portal)throws Exception{
        var expected=new ArrayList<>(List.of("respawn","change_difficulty","entity_event","commands","player_position","set_chunk_cache_center",
                "player_abilities","initialize_border","set_time","set_default_spawn_position"));
        if(who.weathered())expected.addAll(List.of("game_event","game_event","game_event"));
        expected.addAll(List.of("game_event","ticking_state","ticking_step","container_set_content","set_held_slot","post_effects"));
        PlayJoinBootstrap.PlayerPosition arrived=null;
        for(var name:expected){
            var p=c.read();equal(packetName(p),name);
            switch(name){
                case "respawn" -> {
                    var spawn=PlayRespawnPackets.readRespawn(p).spawn();
                    equal(spawn.dimension(),who.to());equal(spawn.portalCooldown(),portal);
                    equal(spawn.dimensionType(),who.to().equals(OVERWORLD)?0:3);
                }
                case "entity_event" -> equal(PlayJoinBootstrap.readEntityEvent(p).entityId(),who.entity());
                case "player_position" -> {
                    arrived=PlayJoinBootstrap.readPosition(p);
                    equal(pos(arrived),who.destination());
                    equal(new AuthoritativeMovement.Angles(arrived.yaw(),arrived.pitch()),who.arrival());
                }
                case "set_held_slot" -> equal(PlayJoinPackets.readHeldSlot(p),held);
                default -> { }
            }
        }
        return Objects.requireNonNull(arrived);
    }
    private static boolean loaded(Peer p){
        var s=p.owner.latest.get();return s!=null&&s.loaded()&&!s.awaitingTeleport();
    }
    private static Map<Path,byte[]> files(Path root)throws IOException {
        var out=new HashMap<Path,byte[]>();
        try(var walk=Files.walk(root)){
            for(var p:walk.filter(Files::isRegularFile).toList())
                if(!p.getFileName().toString().equals("session.lock"))out.put(root.relativize(p),Files.readAllBytes(p));
        }
        return out;
    }
}
