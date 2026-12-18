package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.*;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.runtime.SavedPlayerPosition.Position;
import static calcite.runtime.SavedPlayerPosition.Rotation;

public final class PlayerReconnectTest {
    private static final int THRESHOLD=24;
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final calcite.world.BlockPos SPAWN=new calcite.world.BlockPos(0,-63,0);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(101,1),"FirstPlayer",List.of());
    private static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(101,2),"OtherPlayer",List.of());
    private static final ConfigurationPackets.KnownPack CORE=new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");
    private static final UUID SERVER=new UUID(7,8),CLAIMED=new UUID(9,10);
    private static void require(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static void eq(Object x,Object want){if(!Objects.equals(x,want))throw new AssertionError(x+" != "+want);}
    private static void until(java.util.function.BooleanSupplier complete)throws Exception{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!complete.getAsBoolean()&&System.nanoTime()<limit)Thread.sleep(5);
        require(complete.getAsBoolean(),"timed out waiting for authoritative state");
    }

    private static final class Fixture implements PlayerPlacement.LevelAccess {
        final PlayerSaveFiles saves;
        final SavedChunkFeed feed;
        final ChunkPacket preloaded;
        final ExecutorService disk;
        final Set<UUID> active=ConcurrentHashMap.newKeySet();
        final AtomicInteger numbers=new AtomicInteger(700),authChecks=new AtomicInteger();
        final ConcurrentLinkedQueue<Peer> peers=new ConcurrentLinkedQueue<>();
        final Map<UUID,CompletableFuture<Void>> pendingSaves=new ConcurrentHashMap<>();
        final AtomicBoolean holdFirstSave=new AtomicBoolean(true);
        final CountDownLatch firstSaveEntered=new CountDownLatch(1), firstSaveRelease=new CountDownLatch(1), reconnectWaiting=new CountDownLatch(1);
        Fixture(Path root, ExecutorService disk)throws Exception{
            this.disk=disk;
            saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var player:List.of(A,B)){
                saves.save(player.id(),PlayerSaveFiles.withPose(new NbtCodec.CompoundTag(Map.of("FixtureOwner",new NbtCodec.StringTag(player.name()))),
                        DIM,new Position(.5,-63,.5),new Rotation(0,0)));
            }
            Path dir=root.resolve("region");
            var names=VanillaWorldRegistries.v26_4_1();
            var stone=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates().size(),0);stone.set(0,0,0,1);
            var sec=ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates(),stone);
            var data=new LinkedHashMap<>(ChunkNbtDocument.createFull(CHUNK,-4).withSection(sec).tag().children());
            data.put("isLightOn",new NbtCodec.ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,0,0,true)){
                file.write(CHUNK,NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(data))),AnvilCompression.DEFLATE);
            }
            feed=SavedChunkFeed.vanilla(dir,new SavedChunkFeed.Dimension(-64,1,true),(c,e)->Optional.empty());
            preloaded=feed.read(CHUNK).orElseThrow();
        }
        public List<String> dimensions(){return List.of(DIM);}
        public PlayerPlacement.Spawn worldSpawn(){return new PlayerPlacement.Spawn(DIM,SPAWN,new Rotation(0,0));}
        public boolean worldSpawnPending(){return false;}
        public double distanceToBorder(String d,int x,int z){return 29_999_984;}
        public void requestSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture known pose");}
        public boolean full(String d,ChunkPos c){return d.equals(DIM)&&c.equals(preloaded.position());}
        public void touchSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture known pose");}
        public OptionalInt safeColumnY(String d,int x,int z){throw new AssertionError("fixture known pose");}
        public int fixupHeight(String d,calcite.world.BlockPos p){throw new AssertionError("fixture known pose");}
        public void requestSpawnArea(String d,ChunkPos c,int n){eq(c,CHUNK);eq(n,3);}
        public int loadingLevel(String d,ChunkPos c){return full(d,c)?33:34;}
        public void updateEntities(String d,ChunkPos c,int n){}
        public boolean entitiesLoaded(String d,ChunkPos c){return full(d,c);}
        public void keepSpawnArea(String d,ChunkPos c,int n){}
        void saveLater(LoginPackets.Profile profile,NbtCodec.CompoundTag original,AuthoritativeMovement.Snapshot end){
            var p=end.position();var r=end.facing();
            var doc=PlayerSaveFiles.withPose(original,DIM,new Position(p.x(),p.y(),p.z()),new Rotation(r.yaw(),r.pitch()));
            pendingSaves.put(profile.id(),CompletableFuture.runAsync(()->{
                try{
                    if(profile.equals(A)&&holdFirstSave.compareAndSet(true,false)){
                        firstSaveEntered.countDown();
                        if(!firstSaveRelease.await(7,TimeUnit.SECONDS))throw new IOException("fixture save gate timed out");
                    }
                    saves.save(profile.id(),doc);
                }catch(InterruptedException e){Thread.currentThread().interrupt();throw new CompletionException(e);}
                catch(IOException e){throw new UncheckedIOException(e);}
            },disk));
        }
        NbtCodec.CompoundTag initial(LoginPackets.Profile profile)throws IOException{
            var f=pendingSaves.get(profile.id());
            if(f!=null)try{if(!f.isDone())reconnectWaiting.countDown();f.get(6,TimeUnit.SECONDS);}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
            catch(ExecutionException|TimeoutException e){throw new IOException("prior save did not finish",e);}
            return saves.load(profile.id()).orElseThrow().data();
        }
    }

    private static final class Peer implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final Fixture f;
        final LoginPackets.Profile profile;
        final ConfigSpawnBridge spawn=new ConfigSpawnBridge(this,1,Duration.ofSeconds(4));
        final BoundedPlayTranscript play=new BoundedPlayTranscript(this,24,4,Duration.ofSeconds(3));
        final AtomicReference<AuthoritativeMovement.Snapshot> latest=new AtomicReference<>();
        volatile NbtCodec.CompoundTag initialData;
        volatile PlayPreChunkJoin tail;
        final AtomicInteger closed=new AtomicInteger();
        AuthoritativeMovement movement;
        Peer(Fixture f,LoginPackets.Profile profile){this.f=f;this.profile=profile;}
        public PlayerPlacement begin(Result authenticated)throws IOException{
            eq(authenticated.profile(),profile);
            return PlayerPlacement.begin(profile.id(),new PlayerPlacement.Settings(PlayJoinPackets.GameMode.SURVIVAL,false,10),f,
                    id->{eq(id,profile.id());return Objects.requireNonNull(initialData);},()->17);
        }
        public void recheckAdmission(Result finalOptions){eq(finalOptions.profile(),profile);}
        public int nextEntityId(){return f.numbers.getAndIncrement();}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            var p=joined.position();var r=joined.rotation();
            var prefix=JoinWirePrefix.of(joined,List.of(new JoinWirePrefix.Dimension(DIM,0,-63,PlayJoinPackets.Difficulty.NORMAL,true,false)),
                    new JoinWirePrefix.Settings(false,2,2,2,false,false,false,true,false));
            var floorCell=new calcite.game.BlockPos(0,-64,0);
            var floor=new BodyKinematics.Contact(floorCell,ShapeCollision.Shape.of(new Aabb(0,-64,0,1,-63,1)));
            var geometry=new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
                public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot state,Aabb box,MovementCollisionWorld.Query q){
                    return floor.shape().boxes().getFirst().intersects(box)?List.of(floor):List.of();
                }
                public boolean isAir(AuthoritativeMovement.Snapshot state,calcite.game.BlockPos cell){return !cell.equals(floorCell);}
            });
            var pos=new Vec3(p.x(),p.y(),p.z());var look=new AuthoritativeMovement.Angles(r.yaw(),r.pitch());
            movement=new AuthoritativeMovement(geometry,pos,look);
            var warp=movement.teleport(pos,look);
            var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),
                    joined.mode(),true,0,Optional.empty(),0,true);
            tail=new PlayPreChunkJoin(List.of(),self,new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,15),
                    new PlayLevelInfoPackets.Time(0,List.of()),new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(DIM,SPAWN),0,0),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(0,0),List.of(),
                    new PlayLevelInfoPackets.Content(0,0,List.of(PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty()));
            var tab=new PlayRecipePackets.BookTab(false,false);
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)24),
                    new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp)),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("isolated reconnect fixture"),Optional.empty()));
        }
        public BoundedPlayTranscript.Session open(Result auth){
            eq(auth.profile(),profile);require(f.active.add(profile.id()),"duplicate active owner");
            var chunks=new SavedChunkViewSource(f.feed,2);
            return new BoundedPlayTranscript.Session(new PlayMotionBinding(movement,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                    new PlayerChunkView(chunks,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK),
                    chunks,2,2,movement.snapshot(),(a,reply)->latest.set(reply.snapshot()));
        }
        public void closed(Result auth,BoundedPlayTranscript.CloseInfo end){
            eq(auth.profile(),profile);
            eq(end.reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
            require(f.active.remove(profile.id()),"closed a different player");
            eq(closed.incrementAndGet(),1);
            f.saveLater(profile,initialData,end.snapshot());
        }
        LoginConfigurationSession.PreparedSpawn prepare(Result authenticated)throws IOException{
            initialData=f.initial(authenticated.profile()); // admission waits for prior disk save, not the tick owner
            var lease=spawn.prepare(authenticated);
            return new LoginConfigurationSession.PreparedSpawn(){
                public PlayJoinBootstrap.Bootstrap admit(Result a)throws IOException{return lease.admit(a);}
                public Optional<PlayPreChunkJoin> preChunkTail(Result a){eq(a.profile(),profile);return Optional.of(tail);}
                public void close()throws IOException{lease.close();}
            };
        }
        Result serve(Socket peer)throws Exception{
            var config=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),List.of(CORE),List.of(),List.of());
            var login=new LoginConfigurationSession((name,digest,address)->{
                require(address.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"online exchange inputs");
                f.authChecks.incrementAndGet();return name.equals(profile.name())?Optional.of(profile):Optional.empty();
            },config,SERVER,THRESHOLD,true);
            peer.setSoTimeout(9000);
            return login.runWithPlayConversation(peer.getInputStream(),peer.getOutputStream(),peer.getInetAddress(),this::prepare,
                    (auth,channel)->play.run(auth,new BoundedPlayTranscript.PacketChannel(){
                        public byte[] receive()throws IOException{return channel.receive();}
                        public void send(byte[] body)throws IOException{channel.send(body);}
                        public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                    }));
        }
    }

    private static final class Client implements AutoCloseable {
        final Socket socket=new Socket();
        private InputStream in;
        private OutputStream out;
        private TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        private PlayJoinBootstrap.PlayerPosition pos;
        final Future<Result> completion;
        int entity;
        Client(ServerSocket listener,ExecutorService pipe,Peer expected)throws Exception{
            expected.f.peers.add(expected);
            completion=pipe.submit(()->{try(var server=listener.accept()){return expected.serve(server);}});
            socket.connect(listener.getLocalSocketAddress(),5000);socket.setSoTimeout(9000);
            in=socket.getInputStream();out=socket.getOutputStream();join(expected.profile);
        }
        byte[] read()throws IOException{
            byte[] p=frames.read(in);if(p==null)throw new EOFException("missing expected packet");return p;
        }
        void send(byte[] body)throws IOException{frames.write(out,body);out.flush();}
        void join(LoginPackets.Profile profile)throws Exception{
            send(LoginPackets.writeHello(new LoginPackets.Hello(profile.name(),CLAIMED)));
            var challenge=LoginPackets.readServerKey(read());var key=SessionCrypto.generateKey();
            var crypto=SessionCrypto.derive(779,challenge.salt(),true,false,key,profile.name(),challenge.publicKey(),challenge.serverId());
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(key.getPublic().getEncoded(),crypto.integrityDigest())));
            eq(LoginPackets.readApplyOptions(read()),LoginPackets.ENCRYPTION);send(LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,crypto.cipher(true,false));out=new CipherOutputStream(out,crypto.cipher(false,true));
            eq(LoginPackets.readCompression(read()),THRESHOLD);
            eq(LoginPackets.readFinished(read()).profile(),profile);
            send(LoginPackets.writeLoginAcknowledged());frames=new TcpFrameCodec(THRESHOLD);
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,read());ConfigurationPackets.readEnabledFeatures(read());
            eq(ConfigurationPackets.readKnownPacks(CLIENTBOUND,read()),List.of(CORE));
            send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of(CORE)));ConfigurationPackets.readTags(read());
            require(Arrays.equals(read(),ConfigurationPackets.finish()),"configuration ready only after spawn gate");
            send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<22;i++){
                byte[] packet=read();String name=PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(packet).varInt());
                if(i==0)entity=PlayJoinPackets.readLogin(packet).entityId();
                if(name.equals("player_position"))pos=PlayJoinBootstrap.readPosition(packet);
            }
            PlayWorldPackets.readBatchStart(read());eq(ChunkPacket.decode(read()).position(),CHUNK);
            eq(PlayWorldPackets.readBatchFinish(read()),1);send(PlayWorldPackets.writeBatchAcknowledged(30));
            send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),pos.z(),pos.yaw(),pos.pitch())));
            send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        void leave(LoginPackets.Profile profile)throws Exception{
            socket.shutdownOutput();eq(completion.get(8,TimeUnit.SECONDS).profile(),profile);
        }
        public void close()throws IOException{socket.close();}
    }

    private static void run(Path folder)throws Exception{
        try(var disk=Executors.newSingleThreadExecutor();var pipe=Executors.newVirtualThreadPerTaskExecutor();
            var owner=Executors.newSingleThreadExecutor();var listener=new ServerSocket()){
            var f=new Fixture(folder,disk);var stopping=new AtomicBoolean();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(9000);
            var ticker=owner.submit(()->{
                try{
                    while(!stopping.get()){
                        long now=System.nanoTime()/1_000_000;
                        for(var p:f.peers){p.spawn.tick();p.play.tick(now);}
                        Thread.sleep(5);
                    }
                }finally{for(var p:f.peers){p.play.shutdownOnCoordinator();p.spawn.shutdownOnCoordinator();}}
                return null;
            });
            try{
                var first=new Peer(f,A);var other=new Peer(f,B);
                try(var a=new Client(listener,pipe,first);var b=new Client(listener,pipe,other)){
                    eq(f.active,Set.of(A.id(),B.id()));require(a.entity!=b.entity,"different runtime IDs");
                    a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(.75,-63,.5,31,9,1)));
                    a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                    a.leave(A);eq(first.closed.get(),1);eq(f.active,Set.of(B.id()));
                    // Start the reconnect while its predecessor's actual disk write is held.
                    require(f.firstSaveEntered.await(5,TimeUnit.SECONDS),"first save started");
                    var again=new Peer(f,A);
                    var reopen=pipe.submit(()->new Client(listener,pipe,again));
                    try {
                        require(f.reconnectWaiting.await(5,TimeUnit.SECONDS),"reconnect is waiting on prior save");
                        require(!reopen.isDone(),"reconnect cannot see stale .dat");
                        eq(SavedPlayerPosition.read(f.saves.load(A.id()).orElseThrow().data()).position().orElseThrow().x(),.5);
                        // The other socket still handles ingress on the same tick owner while A waits.
                        b.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(42,-3,1)));
                        b.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                        until(()->other.latest.get()!=null&&other.latest.get().facing().yaw()==42f);
                        require(!f.pendingSaves.containsKey(B.id()),"do not save/clear the other peer");
                    } finally{f.firstSaveRelease.countDown();}
                    try(var resumed=reopen.get(8,TimeUnit.SECONDS)){
                        eq(resumed.pos.x(),.75);eq(resumed.pos.yaw(),31f);eq(resumed.pos.pitch(),9f);
                        require(resumed.entity!=a.entity&&resumed.entity!=b.entity,"fresh IDs for reconnect, no hot restart");
                        eq(f.active,Set.of(A.id(),B.id()));
                        var restored=f.saves.load(A.id()).orElseThrow();
                        eq(restored.data().children().get("FixtureOwner"),new NbtCodec.StringTag(A.name()));
                        eq(restored.from(),PlayerSaveFiles.From.CURRENT);
                        var untouched=f.saves.load(B.id()).orElseThrow();
                        eq(SavedPlayerPosition.read(untouched.data()).rotation().orElseThrow(),new Rotation(0,0));
                        resumed.leave(A);
                    }
                    eq(f.active,Set.of(B.id()));
                    b.leave(B);eq(other.closed.get(),1);require(f.active.isEmpty(),"all owner sessions drained");
                    f.pendingSaves.get(A.id()).get(5,TimeUnit.SECONDS);f.pendingSaves.get(B.id()).get(5,TimeUnit.SECONDS);
                    eq(f.authChecks.get(),3);require(f.saves.load(CLAIMED).isEmpty(),"claimed UUID never persisted");
                    eq(SavedPlayerPosition.read(f.saves.load(B.id()).orElseThrow().data()).rotation().orElseThrow(),new Rotation(42,-3));
                    until(()->f.peers.stream().allMatch(p->p.spawn.pending()==0&&!p.play.connected()));
                }
            }finally{f.firstSaveRelease.countDown();stopping.set(true);ticker.get(5,TimeUnit.SECONDS);}
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("calcite-player-reconnect");
        try{run(dir);}
        finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        System.out.println("Two-peer reconnect: independent verified fixture identities, real TCP/Anvil/GZIP, persisted authoritative pose and isolated cleanup passed");
    }
}
