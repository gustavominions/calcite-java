package calcite.world;

import calcite.game.ChunkDistanceManager.EntityReadiness;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.wire.MinecraftProtocol.State.*;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class SharedSavedWorldDistanceTest {
    private record Profile(LoginPackets.Profile verified,int entity,Vec3 origin) {}
    private static final Profile A=new Profile(new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of()),301,SAVED);
    private static final Profile B=new Profile(new LoginPackets.Profile(new UUID(501,177),"SecondPlayer",List.of()),302,new Vec3(-.5,64,-2.5));
    private static final ChunkPos NEW_CENTER=new ChunkPos(0,-1), PROBE=new ChunkPos(2,-1);
    private static final Vec3 B_MOVED=new Vec3(.25,64,-2.5);
    private static final UUID CLAIMED=new UUID(2934,889);
    private record Trace(int players,int holders,SavedDistanceOwner.Levels source,SavedDistanceOwner.Levels next,
                         SavedDistanceOwner.Levels frontier) {}
    private static final class WorldOwner {
        SavedDistanceOwner distances;
        final AtomicReference<Trace> snapshot=new AtomicReference<>();
        final AtomicInteger duplicateDenied=new AtomicInteger();

        DistanceRoute enter(SavedWorldStart.Prepared prepared,PlayerPlacement.Join placement)throws IOException{
            if(distances==null){
                distances=new SavedDistanceOwner(prepared,placement,2,2,true);
                return new DistanceRoute(distances,distances.member());
            }
            var member=distances.member(prepared,placement);
            try{distances.member(prepared,placement);throw new AssertionError("same verified placement enrolled twice");}
            catch(calcite.wire.ProtocolException rejected){require(rejected.getMessage().contains("duplicate"),"wrong duplicate denial");}
            duplicateDenied.incrementAndGet();
            return new DistanceRoute(distances,member);
        }
        void settle(){
            if(distances==null)return;
            distances.settleBetweenTicks();
            if(distances.members()==0)distances.reclaimUnloaded();
            snapshot.set(new Trace(distances.members(),distances.holders(),distances.levels(CENTER),
                    distances.levels(NEW_CENTER),distances.levels(PROBE)));
        }
    }
    private record Connection(Result auth) {}
    private static final class Peer {
        final Headless host;
        final BoundedPlayTranscript play;
        final ConfigSpawnBridge bridge;
        final SavedWorldStart saved;
        final LoginConfigurationSession session;
        final Profile profile;
        final UUID nonce;
        final AtomicInteger authenticates=new AtomicInteger();

        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,WorldOwner owner,Profile profile)throws IOException{
            saved=world;this.profile=profile;nonce=new UUID(222,profile.entity());
            host=new Headless(saved,registry,profile.verified(),null,owner::enter,profile.entity(),profile.origin());
            bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(8));
            play=new BoundedPlayTranscript(host,24,4,Duration.ofSeconds(4));
            session=new LoginConfigurationSession((name,digest,ip)->{
                require(name.equals(profile.verified().name())&&digest.matches("[0-9A-V]{40}")&&ip.isLoopbackAddress(),"fixture verifier");
                authenticates.incrementAndGet();return Optional.of(profile.verified());
            },saved.configuration(registry,"distance-refcount-fixture"),nonce,32,true);
        }

        Connection accept(ServerSocket listener,ExecutorService storage,Path root)throws Exception{
            try(var peer=listener.accept()){
                peer.setSoTimeout(12000);
                var in=peer.getInputStream();
                equal(MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in)).intent(),MinecraftProtocol.Intent.LOGIN);
                var result=session.runWithPlayConversation(in,peer.getOutputStream(),peer.getInetAddress(),r->{
                    try{host.ready.set(storage.submit(()->new Ready(saved.prepare(r),collision(root))).get(10,TimeUnit.SECONDS));}
                    catch(ExecutionException failed){throw new IOException("shared saved cohort failed",failed.getCause());}
                    catch(TimeoutException delayed){throw new IOException("saved cohort read deadline",delayed);}
                    catch(InterruptedException aborted){Thread.currentThread().interrupt();throw new InterruptedIOException();}
                    var lease=bridge.prepare(r);
                    return new LoginConfigurationSession.PreparedSpawn(){
                        public PlayJoinBootstrap.Bootstrap admit(Result verified)throws IOException{return lease.admit(verified);}
                        public Optional<PlayPreChunkJoin> preChunkTail(Result verified){equal(verified.profile(),profile.verified());return Optional.of(host.tail);}
                        public void close()throws IOException{lease.close();}
                    };
                },(r,channel)->play.run(r,new BoundedPlayTranscript.PacketChannel(){
                    public byte[] receive()throws IOException{return channel.receive();}
                    public void send(byte[] frame)throws IOException{channel.send(frame);}
                    public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                }));
                return new Connection(result);
            }
        }
        Client start(Socket socket,ServerSocket listener,byte[] initial)throws Exception{
            socket.connect(listener.getLocalSocketAddress(),6000);socket.setSoTimeout(12000);
            var client=new Client(socket);
            client.configure(profile.verified(),listener.getLocalPort(),CLAIMED,nonce);
            require(Arrays.equals(client.read(),ConfigurationPackets.finish()),"before-ACK admission gate");
            equal(host.allocated.get(),0);client.send(ConfigurationPackets.acceptedFinish());
            var join=readJoin(client,profile.verified(),profile.entity(),profile.origin());
            PlayWorldPackets.readBatchStart(client.read());
            require(Arrays.equals(client.read(),initial),"different shared source chunk");
            equal(PlayWorldPackets.readBatchFinish(client.read()),1);
            ack(client,join);client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            return client;
        }
    }

    public static void main(String[] args)throws Exception{
        String file=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(file==null){System.out.println("Shared saved distance loopback skipped: requires the pinned local registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(file));
        var root=Files.createTempDirectory("calcite-shared-saved-distance-");
        try{
            var positive=Files.createDirectory(root.resolve("positive"));
            SavedWorldStartTest.setUp(positive);addTerrain(positive);seedSecond(positive);
            var before=bytesByRelativePath(positive);
            run(positive,registry);
            checkSavedBytes(positive,before);
            rejectUnequalCohort(Files.createDirectory(root.resolve("negative")));
            System.out.println("Shared saved distance: two independently verified encrypted peers, identical holder serial after same-chunk leave, remaining movement and complete final drain");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void seedSecond(Path root)throws IOException{
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var first=saves.load(A.verified().id()).orElseThrow().data();
        saves.save(B.verified().id(),PlayerSaveFiles.withPose(first,"fixture:deep",
                new Position(B.origin().x(),B.origin().y(),B.origin().z()),new Rotation(-45,12)));
    }
    private static Result fixtureAuth(Profile p){
        return new Result(p.verified(),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    }
    private static PlayerPlacement.Join commit(SavedWorldStart.Prepared prepared,Result verified,int id)throws IOException{
        var placement=prepared.begin(verified,()->17);
        equal(placement.tick(),PlayerPlacement.State.READY);return placement.commit(()->id);
    }
    private static void denyCohort(SavedDistanceOwner distances,SavedWorldStart.Prepared prepared,PlayerPlacement.Join joined)throws IOException{
        try{distances.member(prepared,joined);throw new AssertionError("wrong world or stale packet cohort shared the graph");}
        catch(calcite.wire.ProtocolException rejected){require(rejected.getMessage().contains("cohort differs"),"unrelated cohort rejection");}
        equal(distances.members(),1);
    }
    private static void rejectUnequalCohort(Path root)throws Exception{
        var here=Files.createDirectory(root.resolve("first"));var other=Files.createDirectory(root.resolve("other"));
        SavedWorldStartTest.setUp(here);seedSecond(here);SavedWorldStartTest.setUp(other);seedSecond(other);
        try(var a=SavedWorldStart.open(here);var b=SavedWorldStart.open(other)){
            var primary=a.prepare(fixtureAuth(A));
            var first=commit(primary,fixtureAuth(A),A.entity());
            var distances=new SavedDistanceOwner(primary,first,2,2,true);
            var sameDataForeign=b.prepare(fixtureAuth(B));
            denyCohort(distances,sameDataForeign,commit(sameDataForeign,fixtureAuth(B),B.entity()));
            addTerrain(here); // explicitly change one real Anvil wall in a throwaway copy while the first snapshot is detached
            var revised=a.prepare(fixtureAuth(B));
            denyCohort(distances,revised,commit(revised,fixtureAuth(B),B.entity()));
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception{
        byte[] source=feed(root).read(CENTER).orElseThrow().encode(), frontier=feed(root).read(PROBE).orElseThrow().encode();
        var worldOwner=new WorldOwner();var stopping=new AtomicBoolean();
        try(var saved=SavedWorldStart.open(root);var listener=new ServerSocket();var aSocket=new Socket();var bSocket=new Socket();
            var network=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();var tick=Executors.newSingleThreadExecutor()){
            var a=new Peer(saved,registry,worldOwner,A);var b=new Peer(saved,registry,worldOwner,B);var peers=List.of(a,b);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(10000);
            var coordinator=tick.submit(()->{
                try{
                    while(!stopping.get()){
                        long now=System.nanoTime()/1_000_000;
                        for(var p:peers){p.bridge.tick();p.play.tick(now);}
                        worldOwner.settle();
                        Thread.sleep(2);
                    }
                }finally{
                    for(var p:peers){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}
                    worldOwner.settle();
                }
                return null;
            });
            try{
                var watchingA=network.submit(()->a.accept(listener,storage,root));
                a.start(aSocket,listener,source);
                until(()->worldOwner.snapshot.get()!=null&&worldOwner.snapshot.get().players()==1);
                var alone=worldOwner.snapshot.get();
                equal(alone.source().simulation(),29);equal(alone.source().holder().orElseThrow().readiness(),EntityReadiness.READY);
                var watchingB=network.submit(()->b.accept(listener,storage,root));
                var clientB=b.start(bSocket,listener,source);
                until(()->worldOwner.snapshot.get()!=null&&worldOwner.snapshot.get().players()==2);
                var shared=worldOwner.snapshot.get();
                equal(shared.source(),alone.source());equal(shared.next(),alone.next());equal(shared.frontier(),alone.frontier());
                equal(shared.holders(),alone.holders());equal(worldOwner.duplicateDenied.get(),1);

                aSocket.shutdownOutput();
                equal(watchingA.get(8,TimeUnit.SECONDS).auth().profile(),A.verified());
                until(()->worldOwner.snapshot.get().players()==1);
                equal(worldOwner.snapshot.get(),alone); // includes original holder serial, simulation and total holders
                require(b.play.connected()&&b.host.closed.get()==null,"A released B's connection");

                move(clientB,B_MOVED,31,7);
                until(()->b.host.movement.get()!=null&&b.host.movement.get().state().position().equals(B_MOVED));
                equal(PlayWorldPackets.readChunkCenter(clientB.read()),new PlayWorldPackets.ChunkCenter(0,-1));
                for(int z=-4;z<=2;z++){
                    var reader=new PacketReader(clientB.read());
                    equal(reader.varInt(),PacketRegistry.id(PLAY,CLIENTBOUND,"forget_level_chunk"));
                    equal(ChunkPos.unpack(reader.i64()),new ChunkPos(-4,z));reader.finish();
                }
                until(()->worldOwner.snapshot.get().next().simulation()==29);
                var after=worldOwner.snapshot.get();
                equal(after.source().simulation(),30);equal(after.source().holder().orElseThrow().serial(),alone.source().holder().orElseThrow().serial());
                equal(after.frontier().holder().orElseThrow().readiness(),EntityReadiness.WAITING);
                clientB.send(PlayWorldPackets.writeBatchAcknowledged(30));
                PlayWorldPackets.readBatchStart(clientB.read());
                require(Arrays.equals(clientB.read(),frontier),"remaining member did not receive the actual edge packet");
                equal(PlayWorldPackets.readBatchFinish(clientB.read()),1);

                bSocket.shutdownOutput();
                equal(watchingB.get(8,TimeUnit.SECONDS).auth().profile(),B.verified());
                until(()->worldOwner.snapshot.get().players()==0&&worldOwner.snapshot.get().holders()==0);
                equal(worldOwner.snapshot.get().source().loading(),45);equal(worldOwner.snapshot.get().source().simulation(),33);
                equal(a.host.closed.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                equal(b.host.closed.get().snapshot().position(),B_MOVED);
                for(var peer:peers){
                    equal(peer.authenticates.get(),1);equal(peer.host.opens.get(),1);equal(peer.host.allocated.get(),1);
                    require(!peer.play.connected(),"socket lease retained after close");
                }
            }finally{stopping.set(true);coordinator.get(8,TimeUnit.SECONDS);}
        }
    }
}
