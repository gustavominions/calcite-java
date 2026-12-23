package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BodyKinematics;
import calcite.game.MovementCollisionWorld;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.ConfigSpawnBridge;
import calcite.runtime.PlayerChunkView;
import calcite.runtime.PlayInventoryIngress;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedChunkViewSource;
import calcite.runtime.SavedDistanceOwner;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

public final class SavedWorldTcpAdmissionTest {
    private static final UUID VERIFIED_ID=new UUID(501,1), MISSING_ID=new UUID(501,4), CLAIMED=new UUID(501,77), SERVER=new UUID(33,44);
    private static final String DEEP="fixture:deep", OVERWORLD="minecraft:overworld", END="minecraft:the_end";
    static final ChunkPos CENTER=new ChunkPos(-1,-1);
    private static final ChunkPos AFTER_CENTER=new ChunkPos(0,-1), EDGE=new ChunkPos(2,-1);
    private static final BlockPos WALL=new BlockPos(-2,64,-1), FLOOR=new BlockPos(-1,63,-1);
    private static final SavedChunkFeed.Dimension NETHER=new SavedChunkFeed.Dimension(0,16,false);
    static final Vec3 SAVED=new Vec3(-.5,64,-.5), ACCEPTED=new Vec3(-.5,64,-.4), CROSSED=new Vec3(.20,64,-.4);
    private static final AuthoritativeMovement.Angles SAVED_LOOK=new AuthoritativeMovement.Angles(-45,12);
    private static final int ENTITY=301, THRESHOLD=32;

    record Ready(SavedWorldStart.Prepared prepared,MovementCollisionWorld collision){}
    record DistanceRoute(SavedDistanceOwner owner,SavedDistanceOwner.Member member){}
    @FunctionalInterface interface DistanceEnrolment {
        DistanceRoute join(SavedWorldStart.Prepared prepared,PlayerPlacement.Join committed)throws IOException;
    }
    static final class Headless implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final SavedWorldStart world;
        final PinnedVanillaRegistrySnapshot registries;
        final LoginPackets.Profile profile;
        final AtomicInteger allocated=new AtomicInteger(),opens=new AtomicInteger();
        final AtomicReference<Ready> ready=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> latest=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Result> movement=new AtomicReference<>();
        final AtomicReference<BoundedPlayTranscript.CloseInfo> closed=new AtomicReference<>();
        final AtomicReference<PlayMotionBinding.OnFootInput> inputSeen=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> beforeFirstInputTick=new AtomicReference<>();
        private boolean onFootInput,preparedMotion;
        private Thread owner;
        private AuthoritativeMovement player;
        private PlayerPlacement.Join join;
        volatile PlayPreChunkJoin tail;
        PlayJoinBootstrap.Bootstrap boot;
        final TicketProbe tickets;
        final DistanceEnrolment shared;
        final int entity;
        final Vec3 origin;
        SavedDistanceOwner distance;

        Headless(SavedWorldStart world,PinnedVanillaRegistrySnapshot registries,LoginPackets.Profile profile,TicketProbe tickets){
            this(world,registries,profile,tickets,null,ENTITY,SAVED);
        }
        Headless(SavedWorldStart world,PinnedVanillaRegistrySnapshot registries,LoginPackets.Profile profile,
                 TicketProbe tickets,DistanceEnrolment shared,int entity,Vec3 origin){
            this.world=world;this.registries=registries;this.profile=profile;this.tickets=tickets;
            this.shared=shared;this.entity=entity;this.origin=origin;
        }
        void enableFixtureOnFootInput(){
            if(owner!=null)throw new IllegalStateException("fixture actor already bound");
            onFootInput=true;
        }
        void enableFixturePreparedMotion(){
            if(owner!=null)throw new IllegalStateException("fixture actor already bound");
            preparedMotion=true;
        }
        boolean usesPreparedMotion(){return preparedMotion;}
        private void checkOwner(){
            if(owner==null)owner=Thread.currentThread();
            require(owner==Thread.currentThread()&&!owner.isVirtual(),"gameplay ran off coordinator");
        }
        public PlayerPlacement begin(Result authenticated)throws IOException {
            checkOwner();equal(authenticated.profile(),profile);
            return ready.get().prepared().begin(authenticated,()->17);
        }
        public void recheckAdmission(Result authenticated){checkOwner();equal(authenticated.profile(),profile);}
        public int nextEntityId(){checkOwner();equal(allocated.incrementAndGet(),1);return entity;}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result verified,PlayerPlacement.Join joined)throws IOException{
            checkOwner();equal(joined.player(),profile.id());equal(joined.position(),new SavedPlayerPosition.Position(origin.x(),origin.y(),origin.z()));
            join=joined;
            var p=joined.position();var r=joined.rotation();var clientAbilities=joined.abilities();
            var checked=ready.get().prepared();
            AuthoritativeMovement.World geometry;
            if(preparedMotion){
                var impostor=new Result(new LoginPackets.Profile(CLAIMED,verified.profile().name(),List.of()),
                        verified.clientInformation(),verified.clientBrand(),verified.acceptedAllKnownPacks());
                try{checked.collision(impostor,joined);throw new AssertionError("unverified profile received saved collision");}
                catch(calcite.wire.ProtocolException expected){require(expected.getMessage().contains("another profile"),"unrelated border owner denial");}
                geometry=checked.collision(verified,joined);
                try{checked.collision(verified,joined);throw new AssertionError("saved collision granted twice");}
                catch(calcite.wire.ProtocolException expected){require(expected.getMessage().contains("already granted"),"unrelated duplicate collision denial");}
            }else geometry=ready.get().collision();
            player=new AuthoritativeMovement(geometry,new Vec3(p.x(),p.y(),p.z()),new AuthoritativeMovement.Angles(r.yaw(),r.pitch()));
            player.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.valueOf(joined.mode().name()),
                    new AuthoritativeMovement.Abilities(clientAbilities.flying(),clientAbilities.mayFly(),clientAbilities.flyingSpeed()),
                    AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
            var warp=player.teleport(player.snapshot().position(),player.snapshot().facing());
            var prefix=ready.get().prepared().prefix(registries,verified,joined,20,2,2,false);
            var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),joined.mode(),
                    true,0,Optional.empty(),0,true);
            var center=joined.chunk();
            tail=new PlayPreChunkJoin(List.of(),self,preparedMotion?checked.border(verified,joined):world.border(),world.time(registries),world.worldSpawn(),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(center.x(),center.z()),List.of(),
                    new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty()));
            var tab=new PlayRecipePackets.BookTab(false,false);
            var command=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            return boot=new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)24),new CommandTreePacket.Tree(List.of(command),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp)),
                    new PlayJoinBootstrap.ServerData(new StringTag(world.metadata().name()),Optional.empty()));
        }
        public BoundedPlayTranscript.Session open(Result authenticated)throws IOException{
            return open(authenticated, null);
        }
        boolean inventoryReady(){
            checkOwner();
            return player.snapshot().loaded() && !player.snapshot().awaitingTeleport();
        }
        BoundedPlayTranscript.Session open(Result authenticated,PlayInventoryIngress inventory)throws IOException{
            return open(authenticated, inventory, null, null);
        }
        BoundedPlayTranscript.Session open(Result authenticated, PlayInventoryIngress inventory,
                                           calcite.runtime.PlayHeldIngress held, calcite.runtime.PlayDigIngress digging)throws IOException{
            return open(authenticated,inventory,held,digging,false);
        }
        BoundedPlayTranscript.Session open(Result authenticated,PlayInventoryIngress inventory,
                                           calcite.runtime.PlayHeldIngress held,calcite.runtime.PlayDigIngress digging,
                                           boolean poseContinuity)throws IOException{
            checkOwner();equal(authenticated.profile(),profile);equal(opens.incrementAndGet(),1);
            // Prepared.packet belongs to the coordinator. Only its detached cached packet crosses to the worker.
            var detached=ready.get().prepared().packet(join.chunk()).orElseThrow();
            var prepared=ready.get().prepared();
            SavedDistanceOwner.Member member=null;
            if(tickets!=null){distance=new SavedDistanceOwner(prepared,join,2,2,true);member=distance.member();}
            if(shared!=null){var chosen=shared.join(prepared,join);distance=chosen.owner();member=chosen.member();}
            var reader=distance==null?null:distance.reader();
            var source=new SavedChunkViewSource(pos->{
                if(reader==null)return pos.equals(detached.position())?Optional.of(detached):Optional.empty();
                if(tickets!=null)tickets.reads.incrementAndGet();
                return poseContinuity&&digging!=null||pos.equals(detached.position())||pos.equals(EDGE)?reader.read(pos):Optional.empty();
            },1);
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var motion=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true,onFootInput);
            var anchor=poseContinuity?prepared.realmAnchor(authenticated,join):null;
            return new BoundedPlayTranscript.Session(motion,
                    view,source,2,1,player.snapshot(),(result,reply)->{
                checkOwner();equal(result.profile(),profile);
                if(onFootInput){
                    var input=motion.onFootInput().orElseThrow();
                    if(input.lastFlags()!=0)beforeFirstInputTick.compareAndSet(null,reply.snapshot());
                    inputSeen.set(input);
                }
                latest.set(reply.snapshot());
                if(reply.result()!=null&&(reply.result().outcome()==AuthoritativeMovement.Outcome.BLOCKED
                        ||reply.result().acted()))movement.set(reply.result());
            },inventory,held,digging,null,anchor,member);
        }
        void betweenTicks(){
            checkOwner();
            if(distance==null)return;
            var pos=player.snapshot().position();
            if(!tickets.advance.get()){
                tickets.before.set(trace(pos));
                return;
            }
            distance.settleBetweenTicks();
            if(closed.get()!=null)distance.reclaimUnloaded();
            tickets.after.set(trace(pos));
        }
        private GraphTrace trace(Vec3 p){
            return new GraphTrace(p,distance.levels(CENTER),distance.levels(AFTER_CENTER),distance.levels(EDGE),distance.holders());
        }
        public void closed(Result authenticated,BoundedPlayTranscript.CloseInfo end){
            checkOwner();equal(authenticated.profile(),profile);
            require(closed.compareAndSet(null,end),"played session closed exactly once");
        }
    }

    public static void main(String[] args)throws Exception{
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){
            StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");
            return;
        }
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(export));
        Path root=Files.createTempDirectory("calcite-saved-tcp");
        try{
            SavedWorldStartTest.setUp(root);
            // A client-claimed UUID also has real saved data. Only the fixture verifier can choose the opened player.
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(CLAIMED,PlayerSaveFiles.withPose(null,OVERWORLD,new SavedPlayerPosition.Position(8.5,64,8.5),
                    new SavedPlayerPosition.Rotation(90,0)));
            addTerrain(root);
            var expected=feed(root).read(CENTER).orElseThrow().encode();
            var before=bytesByRelativePath(root);
            run(root,registry,expected,true);
            run(root,registry,expected,false);
            checkSavedBytes(root,before);
            try(var reopened=SavedWorldStart.open(root)){equal(reopened.metadata().name(),"Earlier world");}
            System.out.println("Saved-world TCP admission: real pinned registries, ACK-gated saved pose, exact Anvil chunk, saved-wall collision, unavailable-world denial and lock cleanup");
        }finally{
            try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("ok");
    }

    static record GraphTrace(Vec3 player,SavedDistanceOwner.Levels origin,SavedDistanceOwner.Levels adjacent,
                             SavedDistanceOwner.Levels edge,int total){}
    static final class TicketProbe {
        final AtomicBoolean advance=new AtomicBoolean();
        final AtomicReference<GraphTrace> before=new AtomicReference<>(),after=new AtomicReference<>();
        final AtomicInteger reads=new AtomicInteger();
    }
    static void withDistance(PinnedVanillaRegistrySnapshot registry)throws Exception{
        Path root=Files.createTempDirectory("calcite-owner-distance-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);
            var contents=bytesByRelativePath(root);
            run(root,registry,feed(root).read(CENTER).orElseThrow().encode(),true,new TicketProbe());
            checkSavedBytes(root,contents);
        }finally{
            try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registries,byte[] expected,boolean succeeds)throws Exception{
        run(root,registries,expected,succeeds,null);
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registries,byte[] expected,boolean succeeds,TicketProbe tickets)throws Exception{
        var profile=new LoginPackets.Profile(succeeds?VERIFIED_ID:MISSING_ID,succeeds?"LoadedPlayer":"MissingPlayer",List.of());
        var mayLoad=new CountDownLatch(1);
        var loading=new CountDownLatch(1);
        var stop=new AtomicBoolean();
        var verified=new AtomicInteger();
        try(var saved=SavedWorldStart.open(root); var launch=new ServerSocket(); var clientSocket=new Socket();
            var network=Executors.newVirtualThreadPerTaskExecutor();
            var storage=Executors.newSingleThreadExecutor(r->Thread.ofPlatform().name("saved-tcp-fixture-storage").unstarted(r));
            var coordinator=Executors.newSingleThreadExecutor()){
            var host=new Headless(saved,registries,profile,tickets);
            var bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(8));
            var play=new BoundedPlayTranscript(host,16,4,Duration.ofSeconds(4));
            var config=saved.configuration(registries,"calcite-fixture");
            var login=new LoginConfigurationSession((name,digest,ip)->{
                require(ip.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"fixture verification transport");
                verified.incrementAndGet();
                return profile.name().equals(name)?Optional.of(profile):Optional.empty();
            },config,SERVER,THRESHOLD,true);
            launch.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));
            require(launch.getInetAddress().isLoopbackAddress(),"fixture listener is loopback-only");
            launch.setSoTimeout(9000);
            var owner=coordinator.submit(()->{
                try{
                    while(!stop.get()){
                        bridge.tick();play.tick(System.nanoTime()/1_000_000);
                        if(tickets!=null)host.betweenTicks();
                        Thread.sleep(2);
                    }
                }finally{play.shutdownOnCoordinator();bridge.shutdownOnCoordinator();}
                return null;
            });
            var socketTask=network.submit(()->{
                try(var accepted=launch.accept()){
                    accepted.setSoTimeout(10000);
                    var input=accepted.getInputStream();
                    var route=MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(input));
                    equal(route.intent(),MinecraftProtocol.Intent.LOGIN);equal(route.protocolVersion(),779);
                    equal(route.port(),launch.getLocalPort());
                    return login.runWithPlayConversation(input,accepted.getOutputStream(),accepted.getInetAddress(),auth->{
                        loading.countDown();
                        var disk=storage.submit(()->{
                            require(Thread.currentThread().getName().equals("saved-tcp-fixture-storage"),"storage lane identity");
                            if(!mayLoad.await(8,TimeUnit.SECONDS))throw new IOException("fixture storage gate timed out");
                            return new Ready(saved.prepare(auth),collision(root));
                        });
                        try{host.ready.set(disk.get(9,TimeUnit.SECONDS));}
                        catch(InterruptedException aborted){Thread.currentThread().interrupt();throw new InterruptedIOException("fixture world prepare interrupted");}
                        catch(ExecutionException failed){
                            if(failed.getCause() instanceof IOException io)throw io;
                            throw new IOException("fixture world load failed",failed.getCause());
                        } catch(TimeoutException failed){throw new IOException("fixture world read deadline",failed);}
                        var reservation=bridge.prepare(auth);
                        return new LoginConfigurationSession.PreparedSpawn(){
                            public PlayJoinBootstrap.Bootstrap admit(Result finalResult)throws IOException{return reservation.admit(finalResult);}
                            public Optional<PlayPreChunkJoin> preChunkTail(Result finalResult){
                                equal(finalResult.profile(),profile);return Optional.ofNullable(host.tail);
                            }
                            public void close()throws IOException{reservation.close();}
                        };
                    },(auth,channel)->play.run(auth,new BoundedPlayTranscript.PacketChannel(){
                        public byte[] receive()throws IOException{return channel.receive();}
                        public void send(byte[] body)throws IOException{channel.send(body);}
                        public void stopReading()throws IOException{if(!accepted.isInputShutdown())accepted.shutdownInput();}
                    }));
                }
            });
            try{
                clientSocket.connect(launch.getLocalSocketAddress(),6000);
                clientSocket.setSoTimeout(10000);
                var client=new Client(clientSocket);
                client.configure(profile,launch.getLocalPort());
                require(loading.await(5,TimeUnit.SECONDS),"wire did not request saved world");
                equal(host.allocated.get(),0);equal(host.opens.get(),0);equal(host.ready.get(),null);equal(bridge.pending(),0);
                mayLoad.countDown();
                if(!succeeds){
                    try{socketTask.get(8,TimeUnit.SECONDS);throw new AssertionError("missing terrain permitted Play");}
                    catch(ExecutionException refused){
                        require(refused.getCause() instanceof IOException io&&io.getMessage().contains("missing required FULL Anvil"),
                                "wrong world-read denial: "+refused.getCause());
                    }
                    equal(client.next(),null);equal(verified.get(),1);equal(host.allocated.get(),0);
                    require(!play.connected()&&host.closed.get()==null,"failed prepare did not open play");
                    return;
                }
                require(Arrays.equals(client.read(),ConfigurationPackets.finish()),"spawn readiness precedes Configuration Finish");
                equal(host.allocated.get(),0);equal(host.opens.get(),0);
                client.send(ConfigurationPackets.acceptedFinish());
                var first=readJoin(client,profile);
                if(tickets!=null){
                    until(()->tickets.before.get()!=null);
                    var before=tickets.before.get();equal(before.player(),SAVED);equal(before.total(),0);
                    assertLevels(before.origin(),45,33,null);
                    equal(tickets.reads.get(),0); // owner admitted and packets were encrypted, but no ticket phase ever ran
                    tickets.advance.set(true);
                }
                PlayWorldPackets.readBatchStart(client.read());
                require(Arrays.equals(client.read(),expected),"sent actual saved realm chunk, byte for byte");
                equal(PlayWorldPackets.readBatchFinish(client.read()),1);
                checkLocked(root);
                if(tickets==null)client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                ack(client,first);
                client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                move(client,ACCEPTED,16,7);
                until(()->host.movement.get()!=null);
                equal(host.movement.get().outcome(),AuthoritativeMovement.Outcome.ACCEPTED);
                equal(host.movement.get().state().position(),ACCEPTED);
                // The target intersects a real stone shape read from this same Anvil column.
                move(client,new Vec3(-1.25,64,-.4),19,7);
                var rejected=PlayJoinBootstrap.readPosition(client.read());
                equal(rejected.teleportId(),first.teleportId()+1);
                equal(new Vec3(rejected.x(),rejected.y(),rejected.z()),ACCEPTED);
                equal(host.movement.get().outcome(),AuthoritativeMovement.Outcome.BLOCKED);
                ack(client,rejected);
                if(tickets!=null){
                    until(()->tickets.after.get()!=null&&tickets.after.get().origin().loading()==31);
                    var entered=tickets.after.get();
                    assertLevels(entered.origin(),31,29,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    assertLevels(entered.adjacent(),31,30,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    assertLevels(entered.edge(),32,32,calcite.game.ChunkDistanceManager.EntityReadiness.UNLOADED);
                    tickets.advance.set(false);
                    move(client,CROSSED,31,7);
                    until(()->tickets.before.get()!=null&&tickets.before.get().player().equals(CROSSED));
                    var pendingMove=tickets.before.get();
                    // Accepted physical movement / view position is newer than the simulation-distance barrier.
                    assertLevels(pendingMove.origin(),31,29,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    assertLevels(pendingMove.adjacent(),31,30,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    equal(PlayWorldPackets.readChunkCenter(client.read()),new PlayWorldPackets.ChunkCenter(0,-1));
                    for(int z=-4;z<=2;z++){
                        var packet=new PacketReader(client.read());
                        equal(packet.varInt(),PacketRegistry.id(PLAY,CLIENTBOUND,"forget_level_chunk"));
                        equal(ChunkPos.unpack(packet.i64()),new ChunkPos(-4,z));
                        packet.finish();
                    }
                    tickets.advance.set(true);
                    until(()->tickets.after.get()!=null&&tickets.after.get().adjacent().simulation()==29);
                    var crossed=tickets.after.get();
                    assertLevels(crossed.origin(),31,30,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    assertLevels(crossed.adjacent(),31,29,calcite.game.ChunkDistanceManager.EntityReadiness.READY);
                    // It is itself FULL and sendable, but east-of-cohort neighbors can't complete its entity future.
                    assertLevels(crossed.edge(),31,31,calcite.game.ChunkDistanceManager.EntityReadiness.WAITING);
                    client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    PlayWorldPackets.readBatchStart(client.read());
                    require(Arrays.equals(client.read(),feed(root).read(EDGE).orElseThrow().encode()),"different actual Anvil edge packet");
                    equal(PlayWorldPackets.readBatchFinish(client.read()),1);
                }
                clientSocket.shutdownOutput();
                equal(socketTask.get(8,TimeUnit.SECONDS).profile(),profile);
                equal(verified.get(),1);equal(host.allocated.get(),1);equal(host.opens.get(),1);
                require(!play.connected(),"transport lease did not drain");
                var ended=host.closed.get();
                equal(ended.reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                equal(ended.snapshot().position(),tickets==null?ACCEPTED:CROSSED);
                if(tickets!=null){
                    until(()->tickets.after.get()!=null&&tickets.after.get().total()==0);
                    var retired=tickets.after.get();
                    assertLevels(retired.origin(),45,33,null);
                    assertLevels(retired.adjacent(),45,33,null);
                    assertLevels(retired.edge(),45,33,null);
                }
                require(ended.snapshot().loaded()&&!ended.snapshot().awaitingTeleport()&&ended.failure().isEmpty(),
                        "owner did not apply socket's last valid acknowledgement");
            }finally{
                mayLoad.countDown();
                stop.set(true);
                owner.get(8,TimeUnit.SECONDS);
                equal(bridge.pending(),0);
            }
        }
    }
    private static void assertLevels(SavedDistanceOwner.Levels got,int loading,int simulation,calcite.game.ChunkDistanceManager.EntityReadiness completeness){
        equal(got.loading(),loading);equal(got.simulation(),simulation);
        equal(got.holder().map(calcite.game.ChunkDistanceManager.Holder::readiness).orElse(null),completeness);
    }
    private static void checkLocked(Path root)throws Exception{
        try(var ignored=SavedWorldStart.open(root)){
            require(!ignored.realms().isEmpty(),"unexpected empty world");
            throw new AssertionError("opened a second live world lease");
        }catch(IOException expected){require(expected.getMessage().contains("already held"),"unrelated lock failure");}
    }

    static final class Client {
        InputStream in;
        OutputStream out;
        TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        Client(Socket socket)throws IOException{in=socket.getInputStream();out=socket.getOutputStream();}
        void send(byte[] p)throws IOException{frames.write(out,p);out.flush();}
        byte[] next()throws IOException{return frames.read(in);}
        byte[] read()throws IOException{var p=next();if(p==null)throw new EOFException("server closed before expected packet");return p;}
        void configure(LoginPackets.Profile profile,int port)throws Exception{
            configure(profile,port,CLAIMED,SERVER);
        }
        void configure(LoginPackets.Profile profile,int port,UUID claimedId,UUID sessionId)throws Exception{
            configure(profile,port,claimedId,sessionId,false);
        }
        void configure(LoginPackets.Profile profile,int port,UUID claimedId,UUID sessionId,boolean reportPack)throws Exception{
            enterConfiguration(profile,port,claimedId,sessionId,"localhost");
            if(reportPack)send(ConfigurationPackets.writeResourcePackReply(new ConfigurationPackets.ResourcePackReply(
                    new UUID(0,7),ConfigurationPackets.ResourcePackAction.ACCEPTED)));
            send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of())); // full data, not a compact reference-only reply
            int entries=0;
            for(var expected:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER){
                var received=ConfigurationPackets.readRegistry(read());equal(received.id(),expected);
                require(received.entries().stream().allMatch(row->row.data()!=null),"full registry entries carried no data");
                entries+=received.entries().size();
            }
            equal(entries,601);
            require(!ConfigurationPackets.readTags(read()).isEmpty(),"actual synchronized tags");
        }
        void enterConfiguration(LoginPackets.Profile profile,int port,UUID claimedId,UUID sessionId,String host)throws Exception{
            readConfigurationOpening(profile,port,claimedId,sessionId,host);
            equal(ConfigurationPackets.readKnownPacks(CLIENTBOUND,read()).size(),1);
        }
        void readConfigurationOpening(LoginPackets.Profile profile,int port,UUID claimedId,UUID sessionId,String host)throws Exception{
            send(new MinecraftProtocol.Handshake(779,host,port,MinecraftProtocol.Intent.LOGIN).encode());
            send(LoginPackets.writeHello(new LoginPackets.Hello(profile.name(),claimedId)));
            var k=LoginPackets.readServerKey(read());var pair=SessionCrypto.generateKey();
            var crypto=SessionCrypto.derive(779,k.salt(),true,false,pair,profile.name(),k.publicKey(),k.serverId());
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(pair.getPublic().getEncoded(),crypto.integrityDigest())));
            equal(LoginPackets.readApplyOptions(read()),LoginPackets.ENCRYPTION);
            send(LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,crypto.cipher(true,false));out=new CipherOutputStream(out,crypto.cipher(false,true));
            equal(LoginPackets.readCompression(read()),THRESHOLD);
            var login=LoginPackets.readFinished(read());equal(login.profile(),profile);equal(login.sessionId(),sessionId);
            send(LoginPackets.writeLoginAcknowledged());frames=new TcpFrameCodec(THRESHOLD);
            equal(ConfigurationPackets.readCustomPayload(CLIENTBOUND,read()).channel(),"minecraft:brand");
            equal(ConfigurationPackets.readEnabledFeatures(read()),List.of("minecraft:vanilla"));

        }
    }
    static final List<String> PLAY_ORDER=List.of(
            "login","change_difficulty","player_abilities","set_held_slot","update_recipes","entity_event","commands",
            "recipe_book_settings","recipe_book_add","player_position","server_data","player_info_update","player_info_update",
            "initialize_border","set_time","set_default_spawn_position","game_event","ticking_state","ticking_step",
            "set_chunk_cache_center","post_effects","container_set_content");
    private static PlayJoinBootstrap.PlayerPosition readJoin(Client client,LoginPackets.Profile profile)throws Exception{
        return readJoin(client,profile,ENTITY,SAVED);
    }
    static PlayJoinBootstrap.PlayerPosition readJoin(Client client,LoginPackets.Profile profile,int entity,Vec3 origin)throws Exception{
        return readJoin(client,profile,entity,origin,PlayJoinPackets.GameMode.CREATIVE);
    }
    static PlayJoinBootstrap.PlayerPosition readJoin(Client client,LoginPackets.Profile profile,int entity,Vec3 origin,
                                                       PlayJoinPackets.GameMode expectedMode)throws Exception{
        return readJoin(client,profile,entity,origin,expectedMode,
                new PlayLevelInfoPackets.Border(40,-12,3000,3000,0,29_999_984,8,300));
    }
    static PlayJoinBootstrap.PlayerPosition readJoin(Client client,LoginPackets.Profile profile,int entity,Vec3 origin,
                                                       PlayJoinPackets.GameMode expectedMode,PlayLevelInfoPackets.Border expectedBorder)throws Exception{
        return readJoin(client,profile,entity,origin,expectedMode,expectedBorder,null);
    }
    static PlayJoinBootstrap.PlayerPosition readJoin(Client client,LoginPackets.Profile profile,int entity,Vec3 origin,
                                                       PlayJoinPackets.GameMode expectedMode,PlayLevelInfoPackets.Border expectedBorder,
                                                       byte[] expectedBorderBody)throws Exception{
        PlayJoinBootstrap.PlayerPosition position=null;
        for(int i=0;i<PLAY_ORDER.size();i++){
            String name=PLAY_ORDER.get(i);var body=client.read();
            equal(PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt()),name);
            switch(name){
                case "login" -> {
                    var login=PlayJoinPackets.readLogin(body);
                    equal(login.entityId(),entity);equal(login.dimensions(),List.of(OVERWORLD,END,DEEP));
                    equal(login.spawn().dimension(),DEEP);equal(login.spawn().dimensionType(),3);equal(login.spawn().seaLevel(),32);
                    equal(login.spawn().portalCooldown(),9);equal(login.spawn().mode(),expectedMode);
                }
                case "change_difficulty" -> equal(PlayJoinPackets.readDifficulty(body),new PlayJoinPackets.DifficultyChange(PlayJoinPackets.Difficulty.HARD,true));
                case "set_held_slot" -> equal(PlayJoinPackets.readHeldSlot(body),5);
                case "player_position" -> {
                    position=PlayJoinBootstrap.readPosition(body);
                    equal(new Vec3(position.x(),position.y(),position.z()),origin);
                    equal(new AuthoritativeMovement.Angles(position.yaw(),position.pitch()),SAVED_LOOK);
                }
                case "player_info_update" -> {
                    if(i==12)equal(PlayPlayerListPacket.readUpdate(body).entries().getFirst().id(),profile.id());
                }
                case "server_data" -> equal(PlayJoinBootstrap.readServerData(body).motd(),new StringTag("Earlier world"));
                case "initialize_border" -> {
                    equal(PlayLevelInfoPackets.readBorder(body),expectedBorder);
                    if(expectedBorderBody!=null)require(Arrays.equals(body,expectedBorderBody),"native initialized border body differs");
                }
                case "set_time" -> equal(PlayLevelInfoPackets.readTime(body),new PlayLevelInfoPackets.Time(12345,
                        List.of(new PlayLevelInfoPackets.Clock(0,6000,.25f,2.5f),new PlayLevelInfoPackets.Clock(1,120,.75f,0))));
                case "set_default_spawn_position" -> equal(PlayLevelInfoPackets.readSpawn(body),new PlayLevelInfoPackets.Spawn(
                        new PlayJoinPackets.GlobalPos(OVERWORLD,new BlockPos(8,64,8)),91,2));
                case "set_chunk_cache_center" -> equal(PlayWorldPackets.readChunkCenter(body),new PlayWorldPackets.ChunkCenter(CENTER.x(),CENTER.z()));
                default -> { }
            }
        }
        return Objects.requireNonNull(position);
    }
    static void move(Client c,Vec3 pos,float yaw,float pitch)throws IOException{
        c.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(pos.x(),pos.y(),pos.z(),yaw,pitch,1)));
        c.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
    }
    static void ack(Client c,PlayJoinBootstrap.PlayerPosition p)throws IOException{
        c.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(p.teleportId(),p.x(),p.y(),p.z(),p.yaw(),p.pitch())));
    }
    static SavedChunkFeed feed(Path root){
        return SavedChunkFeed.vanilla(root.resolve("dimensions/fixture/deep/region"),NETHER,(pos,nbt)->Optional.empty());
    }
    static void addTerrain(Path root)throws Exception{
        var dir=root.resolve("dimensions/fixture/deep/region");
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var region=AnvilRegionFile.open(dir,CENTER.regionX(),CENTER.regionZ(),false)){
            var original=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var floor=original.section(3).orElseThrow();
            var blocks=floor.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            blocks.set(FLOOR.x()&15,FLOOR.y()&15,FLOOR.z()&15,1);
            var wall=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
            wall.set(WALL.x()&15,WALL.y()&15,WALL.z()&15,1);
            var next=original.withSection(floor.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks))
                    .withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,wall));
            next.writeTo(region,AnvilCompression.DEFLATE,77);
        }
    }
    static MovementCollisionWorld collision(Path root)throws IOException{
        var columns=new HashMap<ChunkPos,WorldChunk>();
        var feed=feed(root);
        for(int x=CENTER.x()-1;x<=CENTER.x()+1;x++)for(int z=CENTER.z()-1;z<=CENTER.z()+1;z++){
            var c=new ChunkPos(x,z);
            columns.put(c,feed.readLoaded(c).orElseThrow().world());
        }
        var shapes=MovementShapeCatalog.builtin();
        return new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
            private int state(int x,int y,int z){
                var c=columns.get(new ChunkPos(x>>4,z>>4));
                if(c==null)throw new IllegalStateException("motion left prepared geometry");
                return c.block(x&15,y,z&15);
            }
            public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot p,Aabb area,MovementCollisionWorld.Query q){
                var out=new ArrayList<BodyKinematics.Contact>();
                for(int z=(int)Math.floor(area.minZ())-1;z<=(int)Math.floor(area.maxZ())+1;z++)
                    for(int y=(int)Math.floor(area.minY())-1;y<=(int)Math.floor(area.maxY())+1;y++)
                        for(int x=(int)Math.floor(area.minX())-1;x<=(int)Math.floor(area.maxX())+1;x++){
                            var shape=shapes.byState(state(x,y,z));
                            if(shape.boxes().isEmpty())continue;
                            var moved=shape.move(x,y,z);
                            if(moved.boxes().stream().anyMatch(area::intersects))
                                out.add(new BodyKinematics.Contact(new calcite.game.BlockPos(x,y,z),moved));
                        }
                return List.copyOf(out);
            }
            public boolean isAir(AuthoritativeMovement.Snapshot p,calcite.game.BlockPos pos){return state(pos.x(),pos.y(),pos.z())==0;}
        });
    }
    static Map<Path,byte[]> bytesByRelativePath(Path root)throws IOException{
        var result=new HashMap<Path,byte[]>();
        try(var files=Files.walk(root)){
            for(var p:files.filter(Files::isRegularFile).toList()){
                if(!p.getFileName().toString().equals("session.lock"))result.put(root.relativize(p),Files.readAllBytes(p));
            }
        }
        return result;
    }
    static void checkSavedBytes(Path root,Map<Path,byte[]> before)throws IOException{
        var after=bytesByRelativePath(root);
        equal(after.keySet(),before.keySet());
        for(var f:before.entrySet())require(Arrays.equals(f.getValue(),after.get(f.getKey())),"saved bytes changed: "+f.getKey());
    }
    static void until(java.util.function.BooleanSupplier condition)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!condition.getAsBoolean()&&System.nanoTime()<until)Thread.sleep(2);
        require(condition.getAsBoolean(),"timed out awaiting owner result");
    }
    static void require(boolean value,String why){if(!value)throw new AssertionError(why);}
    static void equal(Object a,Object b){require(Objects.equals(a,b),a+" != "+b);}
}
