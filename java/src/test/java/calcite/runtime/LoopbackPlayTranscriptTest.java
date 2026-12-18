package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.MovementCollisionWorld;
import calcite.game.BodyKinematics;
import calcite.game.PlayMotionBinding;
import calcite.game.ShapeCollision;
import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.*;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.MinecraftProtocol.State.PLAY;

public final class LoopbackPlayTranscriptTest {
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final String OVERWORLD="minecraft:overworld";
    private static final BlockPos ORIGIN=new BlockPos(0,-63,0);
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(new UUID(1,2),"LocalPlayer",List.of());
    private static final UUID CLAIMED=new UUID(5,6),SERVER=new UUID(9,10);
    private static final ConfigurationPackets.KnownPack CORE=new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");
    private static final int THRESHOLD=24;
    private static void require(boolean yes,String err){if(!yes)throw new AssertionError(err);}
    private static void eq(Object x,Object want){if(!Objects.equals(x,want))throw new AssertionError(x+" != "+want);}

    private static SavedChunkFeed save(Path folder)throws IOException{
        var names=VanillaWorldRegistries.v26_4_1();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates().size(),0);palette.set(0,0,0,1);
        var section=ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates(),palette);
        var root=new LinkedHashMap<>(ChunkNbtDocument.createFull(CHUNK,-4).withSection(section).tag().children());
        root.put("isLightOn",new NbtCodec.ByteTag((byte)1));
        try(var file=AnvilRegionFile.open(folder,0,0,true)){
            file.write(CHUNK,NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(root))),AnvilCompression.DEFLATE);
        }
        return SavedChunkFeed.vanilla(folder,new SavedChunkFeed.Dimension(-64,1,true),(c,e)->Optional.empty());
    }
    private static final class World implements PlayerPlacement.LevelAccess {
        final ChunkPacket preloaded;
        int requested,marked;
        World(ChunkPacket preloaded){this.preloaded=preloaded;}
        public List<String> dimensions(){return List.of(OVERWORLD);}
        public PlayerPlacement.Spawn worldSpawn(){return new PlayerPlacement.Spawn(OVERWORLD,ORIGIN,new SavedPlayerPosition.Rotation(0,0));}
        public boolean worldSpawnPending(){return false;}
        public double distanceToBorder(String d,int x,int z){return 29_999_984;}
        public void requestSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture uses saved position");}
        public boolean full(String d,ChunkPos c){return d.equals(OVERWORLD)&&c.equals(preloaded.position());}
        public void touchSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture uses saved position");}
        public OptionalInt safeColumnY(String d,int x,int z){throw new AssertionError("fixture uses saved position");}
        public int fixupHeight(String d,BlockPos p){throw new AssertionError("fixture uses saved position");}
        // A read-only fixture with one existing FULL chunk; no loader promises the absent neighbors.
        public void requestSpawnArea(String d,ChunkPos c,int r){eq(c,CHUNK);eq(r,3);requested++;}
        public int loadingLevel(String d,ChunkPos c){return full(d,c)?33:34;}
        public void updateEntities(String d,ChunkPos c,int r){marked++;}
        public boolean entitiesLoaded(String d,ChunkPos c){return full(d,c);}
        public void keepSpawnArea(String d,ChunkPos c,int r){}
    }

    private static final class Host implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        private final World world;
        private final SavedChunkFeed feed;
        final AtomicReference<PlayPreChunkJoin> tail=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> snapshot=new AtomicReference<>();
        final AtomicInteger admitted=new AtomicInteger(),opened=new AtomicInteger();
        private AuthoritativeMovement controller;
        Host(World world,SavedChunkFeed feed){this.world=world;this.feed=feed;}
        public PlayerPlacement begin(Result authenticated)throws IOException{
            eq(authenticated.profile(),PROFILE);
            return PlayerPlacement.begin(authenticated.profile().id(),new PlayerPlacement.Settings(PlayJoinPackets.GameMode.SURVIVAL,false,10),
                    world,id->new NbtCodec.CompoundTag(Map.of("Pos",new NbtCodec.ListTag(6,List.of(
                            new NbtCodec.DoubleTag(.5),new NbtCodec.DoubleTag(-63),new NbtCodec.DoubleTag(.5))))),()->17);
        }
        public void recheckAdmission(Result finalOptions){eq(finalOptions.profile(),PROFILE);}
        public int nextEntityId(){return 500+admitted.getAndIncrement();}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            var prefix=JoinWirePrefix.of(joined,List.of(new JoinWirePrefix.Dimension(OVERWORLD,0,-63,PlayJoinPackets.Difficulty.NORMAL,true,false)),
                    new JoinWirePrefix.Settings(false,1,2,2,false,false,false,true,false));
            var p=joined.position();var rot=joined.rotation();
            var cell=new calcite.game.BlockPos(0,-64,0);
            var floor=new BodyKinematics.Contact(cell,ShapeCollision.Shape.of(new Aabb(0,-64,0,1,-63,1)));
            // Minimal geometry matching the only persisted fixture block. Not a production level.
            var geometry=new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
                public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot state,Aabb bounds,MovementCollisionWorld.Query q){
                    return floor.shape().boxes().getFirst().intersects(bounds) ? List.of(floor) : List.of();
                }
                public boolean isAir(AuthoritativeMovement.Snapshot state,calcite.game.BlockPos at){return !at.equals(cell);}
            });
            var pos=new Vec3(p.x(),p.y(),p.z());var facing=new AuthoritativeMovement.Angles(rot.yaw(),rot.pitch());
            controller=new AuthoritativeMovement(geometry,pos,facing);
            var teleport=controller.teleport(pos,facing);
            var self=new PlayPlayerListPacket.Entry(auth.profile().id(),auth.profile().name(),auth.profile().properties(),Optional.empty(),
                    joined.mode(),true,0,Optional.empty(),0,true);
            tail.set(new PlayPreChunkJoin(List.of(),self,new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,15),
                    new PlayLevelInfoPackets.Time(0,List.of()),new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(OVERWORLD,ORIGIN),0,0),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(0,0),List.of(),
                    new PlayLevelInfoPackets.Content(0,0,List.of(PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())));
            var root=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            var tab=new PlayRecipePackets.BookTab(false,false);
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)24),new CommandTreePacket.Tree(List.of(root),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(teleport)),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("local recorded chunk fixture"),Optional.empty()));
        }
        public BoundedPlayTranscript.Session open(Result authenticated){
            eq(authenticated.profile(),PROFILE);eq(opened.incrementAndGet(),1);
            var source=new SavedChunkViewSource(feed,2);
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            return new BoundedPlayTranscript.Session(new PlayMotionBinding(controller,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                    view,source,2,2,controller.snapshot(),(auth,reply)->snapshot.set(reply.snapshot()));
        }
    }
    private static LoginConfigurationSession.SpawnPreparation prepared(ConfigSpawnBridge bridge,Host host){
        return auth->{
            var prepared=bridge.prepare(auth);
            return new LoginConfigurationSession.PreparedSpawn(){
                public PlayJoinBootstrap.Bootstrap admit(Result finalAuth)throws IOException{return prepared.admit(finalAuth);}
                public Optional<PlayPreChunkJoin> preChunkTail(Result finalAuth){eq(finalAuth.profile(),PROFILE);return Optional.of(host.tail.get());}
                public void close()throws IOException{prepared.close();}
            };
        };
    }
    private static final class Client {
        private InputStream in;private OutputStream out;
        private TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        Client(Socket socket)throws IOException{in=socket.getInputStream();out=socket.getOutputStream();}
        void send(byte[] body)throws IOException{frames.write(out,body);out.flush();}
        byte[] receive()throws IOException{byte[] b=frames.read(in);if(b==null)throw new EOFException("fixture client expected packet");return b;}
        String name(byte[] b)throws IOException{return PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(b).varInt());}
        void configure()throws Exception{
            send(LoginPackets.writeHello(new LoginPackets.Hello(PROFILE.name(),CLAIMED)));
            var server=LoginPackets.readServerKey(receive());var client=SessionCrypto.generateKey();
            var keys=SessionCrypto.derive(779,server.salt(),true,false,client,PROFILE.name(),server.publicKey(),server.serverId());
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(client.getPublic().getEncoded(),keys.integrityDigest())));
            eq(LoginPackets.readApplyOptions(receive()),LoginPackets.ENCRYPTION);send(LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,keys.cipher(true,false));out=new CipherOutputStream(out,keys.cipher(false,true));
            eq(LoginPackets.readCompression(receive()),THRESHOLD);
            var finished=LoginPackets.readFinished(receive());eq(finished.profile(),PROFILE);eq(finished.sessionId(),SERVER);
            send(LoginPackets.writeLoginAcknowledged());frames=new TcpFrameCodec(THRESHOLD);
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,receive());ConfigurationPackets.readEnabledFeatures(receive());
            eq(ConfigurationPackets.readKnownPacks(CLIENTBOUND,receive()),List.of(CORE));
            send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of(CORE)));
            ConfigurationPackets.readTags(receive());
            require(Arrays.equals(receive(),ConfigurationPackets.finish()),"finish after prepared FULL chunk");
        }
    }

    enum End { HALF_CLOSE, MALFORMED_INGRESS, COORDINATOR_STOP }
    private static void run(Path folder, End ending)throws Exception{
        var feed=save(folder);var data=feed.read(CHUNK).orElseThrow();var world=new World(data);var host=new Host(world,feed);
        var bridge=new ConfigSpawnBridge(host,2,Duration.ofSeconds(4));
        var play=new BoundedPlayTranscript(host,32,4,Duration.ofSeconds(3));
        var stop=new AtomicBoolean();
        var verifierCalls=new AtomicInteger();
        var config=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),List.of(CORE),List.of(),List.of());
        var login=new LoginConfigurationSession((name,digest,peer)->{
            require(peer.isLoopbackAddress()&&name.equals(PROFILE.name())&&digest.matches("[0-9A-V]{40}"),"verifier test inputs");
            verifierCalls.incrementAndGet();return Optional.of(PROFILE);
        },config,SERVER,THRESHOLD,true);
        try(var listener=new ServerSocket();var socket=new Socket();var sockets=Executors.newVirtualThreadPerTaskExecutor();
            var owner=Executors.newSingleThreadExecutor()){
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(5000);
            var tick=owner.submit(()->{
                try{
                    while(!stop.get()){long now=System.nanoTime()/1_000_000;bridge.tick();play.tick(now);Thread.sleep(5);}
                }finally{play.shutdownOnCoordinator();bridge.shutdownOnCoordinator();}
                return null;
            });
            try{
                var returnValue=sockets.submit(()->{
                    try(var peer=listener.accept()){
                        peer.setSoTimeout(5000);
                        return login.runWithPlayConversation(peer.getInputStream(),peer.getOutputStream(),peer.getInetAddress(),prepared(bridge,host), (auth,channel)->{
                            play.run(auth,new BoundedPlayTranscript.PacketChannel(){
                                public byte[] receive()throws IOException{return channel.receive();}
                                public void send(byte[] packet)throws IOException{channel.send(packet);}
                                public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                            });
                        });
                    }
                });
                socket.connect(listener.getLocalSocketAddress(),4000);socket.setSoTimeout(5000);
                var client=new Client(socket);client.configure();eq(host.admitted.get(),0);eq(host.opened.get(),0);
                client.send(ConfigurationPackets.acceptedFinish());
                var names=new ArrayList<String>();PlayJoinBootstrap.PlayerPosition position=null;
                for(int i=0;i<22;i++){
                    var bytes=client.receive();var name=client.name(bytes);names.add(name);
                    if(i==0){var joined=PlayJoinPackets.readLogin(bytes);eq(joined.entityId(),500);require(joined.onlineMode(),"verifier comes before admission");}
                    if(name.equals("player_position"))position=PlayJoinBootstrap.readPosition(bytes);
                    if(name.equals("set_chunk_cache_center"))eq(PlayWorldPackets.readChunkCenter(bytes),new PlayWorldPackets.ChunkCenter(0,0));
                }
                eq(names,List.of("login","change_difficulty","player_abilities","set_held_slot","update_recipes","entity_event","commands",
                        "recipe_book_settings","recipe_book_add","player_position","server_data","player_info_update","player_info_update",
                        "initialize_border","set_time","set_default_spawn_position","game_event","ticking_state","ticking_step",
                        "set_chunk_cache_center","post_effects","container_set_content"));
                if(position==null)throw new AssertionError("no initial teleport");
                var start=client.receive();PlayWorldPackets.readBatchStart(start);
                var body=client.receive();eq(ChunkPacket.decode(body).position(),CHUNK);require(Arrays.equals(body,data.encode()),"exact saved FULL/lighted chunk body");
                eq(PlayWorldPackets.readBatchFinish(client.receive()),1);
                switch(ending){
                    case HALF_CLOSE -> {
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(position.teleportId(),position.x(),position.y(),position.z(),position.yaw(),position.pitch())));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(37,12,1)));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                        socket.shutdownOutput(); // Owner must drain even if inbound isn't processed yet.
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                        var snapshot=host.snapshot.get();
                        require(snapshot.loaded()&&!snapshot.awaitingTeleport(),"auth teleport and player-loaded reached motion owner before drain: "+snapshot);
                        eq(snapshot.facing(),new AuthoritativeMovement.Angles(37,12));
                        eq(snapshot.position(),new Vec3(.5,-63,.5));
                    }
                    case MALFORMED_INGRESS -> {
                        byte[] ack=PlayWorldPackets.writeBatchAcknowledged(25);
                        client.send(Arrays.copyOf(ack,ack.length-1)); // A framed packet with a truncated float.
                        try{returnValue.get(8,TimeUnit.SECONDS);throw new AssertionError("invalid ACK accepted");}
                        catch(ExecutionException rejected){require(rejected.getCause() instanceof calcite.wire.ProtocolException,"expected protocol denial: "+rejected);}
                        require(!host.snapshot.get().loaded(),"invalid input did not load the player");
                    }
                    case COORDINATOR_STOP -> {
                        // Leave the client up and the server reader waiting. Owner shutdown must
                        // interrupt only the read and still let the result/free resources finish.
                        stop.set(true);tick.get(5,TimeUnit.SECONDS);
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                    }
                }
                eq(verifierCalls.get(),1);eq(host.admitted.get(),1);eq(host.opened.get(),1);
                require(!play.connected(),"transport released after owner drain");
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                while(bridge.pending()>0&&System.nanoTime()<limit)Thread.sleep(5);
                eq(bridge.pending(),0);eq(world.requested,1);require(world.marked>0,"ready entities check reached");
            }finally{stop.set(true);tick.get(5,TimeUnit.SECONDS);}
        }
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("calcite-loopback-play");
        try{for(var end:End.values())run(temp,end);}
        finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Loopback: encrypted compressed 22-packet join, exact Anvil batch, Play ingress, malformed ACK rejection, EOF drain and owner-stop passed");
    }
}
