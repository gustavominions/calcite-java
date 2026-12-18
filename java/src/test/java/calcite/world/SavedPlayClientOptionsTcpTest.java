package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.ConfigSpawnBridge;
import calcite.runtime.PlayerChunkView;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PlayOptionsAudience;
import calcite.runtime.PlaySignedChatAudience;
import calcite.runtime.SavedChunkViewSource;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.*;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.*;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.wire.ConfigurationPackets.ChatVisibility.FULL;
import static calcite.wire.ConfigurationPackets.MainHand.LEFT;
import static calcite.wire.ConfigurationPackets.MainHand.RIGHT;
import static calcite.wire.ConfigurationPackets.ParticleStatus.ALL;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class SavedPlayClientOptionsTcpTest {
    private static final String DIMENSION="fixture:deep";
    static final ChunkPos EDGE=new ChunkPos(3,-1);
    static final Vec3 ORIGIN=new Vec3(-.5,64,-.5);
    private static final Rotation LOOK=new Rotation(-45,12);
    private static final int INITIAL_RADIUS=4, SERVER_VIEW=10;
    private static final HexFormat HEX=HexFormat.of();
    private static final LoginPackets.Profile A=new LoginPackets.Profile(
            UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210"),"OptionsAlice",List.of());
    private static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(520,73),"OptionsBob",List.of());
    private static final byte[] HAT_A=HEX.parseHex("4880010123456789abcdeffedcba987654321000");
    private static final byte[] METADATA_A=HEX.parseHex("66ad020f2a0010003fff");
    private static final String HAT="player_info_update", FORGET="forget_level_chunk", METADATA="set_entity_data";
    private record Notice(ClientInformation settings,int radius,boolean edgeSent) {}

    private static ClientInformation settings(int radius,int skin,boolean left){
        return new ClientInformation("en_us",(byte)radius,FULL,true,skin,left?LEFT:RIGHT,false,true,ALL);
    }

    static final class Peer implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final SavedWorldStart world;
        final PinnedVanillaRegistrySnapshot registry;
        final SavedChunkFeed disk;
        final PlayOptionsAudience audience;
        final LoginPackets.Profile profile,other;
        final int entity,forced;
        final boolean optionsEnabled,flightInput;
        final UUID loginSession;
        ClientInformation initial;
        private PlaySignedChatAudience chat;
        private List<PublicKey> chatKeys;
        private boolean knowsOther;
        final LoginConfigurationSession login;
        final ConfigSpawnBridge bridge;
        final BoundedPlayTranscript play;
        final AtomicInteger checked=new AtomicInteger();
        final AtomicReference<SavedWorldStart.Prepared> ready=new AtomicReference<>();
        final AtomicReference<BoundedPlayTranscript.CloseInfo> close=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> afterMovement=new AtomicReference<>();
        final AtomicReference<Notice> beforeTrack=new AtomicReference<>(),afterTick=new AtomicReference<>();
        volatile PlayPreChunkJoin tail;
        private PlayerPlacement placement;
        private PlayerPlacement.Join joined;
        private AuthoritativeMovement player;
        private BoundedPlayTranscript.Session session;
        private PlayerChunkView view;

        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,SavedChunkFeed disk,PlayOptionsAudience audience,
             LoginPackets.Profile profile,LoginPackets.Profile other,int entity,boolean force)throws IOException{
            this(world,registry,disk,audience,profile,other,entity,force,true,false);
        }

        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,SavedChunkFeed disk,PlayOptionsAudience audience,
             LoginPackets.Profile profile,LoginPackets.Profile other,int entity,boolean force,boolean optionsEnabled,
             boolean flightInput)throws IOException{
            this.world=world;this.registry=registry;this.disk=disk;this.audience=audience;this.profile=profile;this.other=other;this.entity=entity;
            this.optionsEnabled=optionsEnabled;this.flightInput=flightInput;
            forced=force?INITIAL_RADIUS:0;
            initial=settings(force?12:INITIAL_RADIUS,127,false);
            loginSession=new UUID(520,entity);
            login=new LoginConfigurationSession((name,digest,peer)->{
                require(name.equals(profile.name())&&peer.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"explicit local verifier");
                equal(checked.incrementAndGet(),1);
                return Optional.of(profile);
            },world.configuration(registry,"saved-play-options-test"),loginSession,32,true);
            bridge=new ConfigSpawnBridge(this,1,Duration.ofSeconds(8));
            play=new BoundedPlayTranscript(this,24,12,Duration.ofSeconds(4));
        }

        void enableSignedChat(PlaySignedChatAudience chat,List<PublicKey> chatKeys,boolean filtersText,boolean knowsOther){
            require(checked.get()==0,"signed fixture route must be chosen before authentication");
            this.chat=chat;this.chatKeys=List.copyOf(chatKeys);this.knowsOther=knowsOther;
            initial=new ClientInformation(initial.language(),initial.viewDistance(),initial.chatVisibility(),initial.chatColors(),
                    initial.modelCustomisation(),initial.mainHand(),filtersText,initial.allowsListing(),initial.particleStatus());
        }

        boolean observedChatVisibility(ConfigurationPackets.ChatVisibility wanted){
            var snapshot=afterTick.get();
            return snapshot!=null&&snapshot.settings().chatVisibility()==wanted;
        }

        public PlayerPlacement begin(Result verified)throws IOException{
            equal(verified.profile(),profile);
            return placement=ready.get().begin(verified,()->17);
        }

        public void recheckAdmission(Result verified){
            equal(verified.profile(),profile);
            equal(verified.clientInformation(),initial);
        }

        public int nextEntityId(){return entity;}

        public PlayJoinBootstrap.Bootstrap bootstrap(Result verified,PlayerPlacement.Join placement)throws IOException{
            equal(placement.player(),profile.id());
            equal(placement.entityId(),entity);
            joined=placement;
            var pos=placement.position();
            var look=placement.rotation();
            player=new AuthoritativeMovement(ready.get().collision(verified,placement),
                    new Vec3(pos.x(),pos.y(),pos.z()),new AuthoritativeMovement.Angles(look.yaw(),look.pitch()));
            var abilities=placement.abilities();
            player.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.valueOf(placement.mode().name()),
                    new AuthoritativeMovement.Abilities(abilities.flying(),abilities.mayFly(),abilities.flyingSpeed()),
                    AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
            var teleport=player.teleport(player.snapshot().position(),player.snapshot().facing());
            var prefix=ready.get().prefix(registry,verified,placement,20,INITIAL_RADIUS,2,chat!=null);
            var self=listed(profile,placement.mode());
            var known=(profile.equals(B)||knowsOther)?List.of(listed(other,PlayJoinPackets.GameMode.CREATIVE)):List.<PlayPlayerListPacket.Entry>of();
            var center=placement.chunk();
            var empty=PlayLevelInfoPackets.Stack.empty();
            tail=new PlayPreChunkJoin(known,self,ready.get().border(verified,placement),world.time(registry),world.worldSpawn(),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,
                    new PlayWorldPackets.ChunkCenter(center.x(),center.z()),List.of(),
                    new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,empty),empty));
            var tab=new PlayRecipePackets.BookTab(false,false);
            var node=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(entity,(byte)24),new CommandTreePacket.Tree(List.of(node),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(teleport)),
                    new PlayJoinBootstrap.ServerData(new StringTag(world.metadata().name()),Optional.empty()));
        }

        public BoundedPlayTranscript.Session open(Result verified)throws IOException{
            equal(verified.profile(),profile);
            var center=ready.get().packet(joined.chunk()).orElseThrow();
            var source=new SavedChunkViewSource(p->p.equals(center.position())?Optional.of(center):
                    p.equals(EDGE)?disk.read(p):Optional.empty(),8);
            view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var motion=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true,false,flightInput);
            var fresh=new BoundedPlayTranscript.Session(motion,view,source,INITIAL_RADIUS,8,player.snapshot(),(result,reply)->{
                equal(result.profile(),profile);
                afterMovement.set(reply.snapshot());
                if(optionsEnabled&&beforeTrack.get()==null)session.clientOptions().filter(o->!o.equals(initial)).ifPresent(o->
                        beforeTrack.compareAndSet(null,new Notice(o,view.layout().orElseThrow().radius(),view.sent(EDGE))));
            });
            if(!optionsEnabled)return session=fresh;
            try{
                var wrong=new Result(other,verified.clientInformation(),verified.clientBrand(),verified.acceptedAllKnownPacks());
                fresh.withClientOptions(wrong,placement,joined,audience,SERVER_VIEW,forced);
                throw new AssertionError("the other verified profile cannot bind this placement");
            }catch(IllegalArgumentException misbound){/* B cannot borrow A's committed player, or vice versa. */}
            var unstamped=new PlayerPlacement.Join(joined.player(),joined.entityId(),joined.dimension(),joined.position(),joined.rotation(),
                    joined.mode(),joined.previousMode(),joined.selectedSlot(),joined.abilities(),joined.mayBuild(),joined.savedData());
            try{
                fresh.withClientOptions(verified,placement,unstamped,audience,SERVER_VIEW,forced);
                throw new AssertionError("a copied placement cannot authorize the options owner");
            }catch(IllegalArgumentException uncommitted){/* The exact committed placement, not just its data. */}
            return session=fresh.withClientOptions(verified,placement,joined,audience,SERVER_VIEW,forced);
        }

        public void closed(Result verified,BoundedPlayTranscript.CloseInfo end){
            equal(verified.profile(),profile);
            require(close.compareAndSet(null,end),"owner must close exactly once");
        }

        void tick(long now){
            bridge.tick();
            play.tick(now);
            if(optionsEnabled&&session!=null&&close.get()==null){
                var layout=view.layout().orElseThrow();
                afterTick.set(new Notice(session.clientOptions().orElseThrow(),layout.radius(),view.sent(EDGE)));
            }
        }

        Result accept(ServerSocket listener,ExecutorService storage)throws Exception{
            try(var socket=listener.accept()){
                socket.setSoTimeout(12000);
                var in=socket.getInputStream();
                equal(MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in)).intent(),MinecraftProtocol.Intent.LOGIN);
                return login.runWithPlayConversation(in,socket.getOutputStream(),socket.getInetAddress(),verified->{
                    try{ready.set(storage.submit(()->world.prepare(verified)).get(8,TimeUnit.SECONDS));}
                    catch(ExecutionException failure){throw new IOException("prepare saved options",failure.getCause());}
                    catch(TimeoutException timeout){throw new IOException("prepare saved options timed out",timeout);}
                    catch(InterruptedException stop){Thread.currentThread().interrupt();throw new InterruptedIOException();}
                    var token=bridge.prepare(verified);
                    return new LoginConfigurationSession.PreparedSpawn(){
                        public PlayJoinBootstrap.Bootstrap admit(Result current)throws IOException{return token.admit(current);}
                        public Optional<PlayPreChunkJoin> preChunkTail(Result current){equal(current.profile(),profile);return Optional.of(tail);}
                        public void close()throws IOException{token.close();}
                    };
                },(auth,channel)->{
                    var transport=new BoundedPlayTranscript.PacketChannel(){
                        public byte[] receive()throws IOException{return channel.receive();}
                        public void send(byte[] packet)throws IOException{channel.send(packet);}
                        public void stopReading()throws IOException{if(!socket.isInputShutdown())socket.shutdownInput();}
                    };
                    if(chat==null)play.run(auth,transport);
                    else{
                        var adapter=channel.bindChat(chatKeys);
                        var copy=new Result(auth.profile(),auth.clientInformation(),auth.clientBrand(),auth.acceptedAllKnownPacks());
                        try{
                            play.runWithSignedChat(copy,transport,adapter,chat);
                            throw new AssertionError("equal copy must not bind another signed conversation");
                        }catch(ProtocolException expected){require(expected.getMessage().contains("another or nonsecure"),"unrelated trust error");}
                        play.runWithSignedChat(auth,transport,adapter,chat);
                    }
                });
            }
        }
    }

    private static PlayPlayerListPacket.Entry listed(LoginPackets.Profile p,PlayJoinPackets.GameMode mode){
        return new PlayPlayerListPacket.Entry(p.id(),p.name(),List.of(),Optional.empty(),mode,true,0,Optional.empty(),0,true);
    }

    record SavedActor(PlayJoinPackets.GameMode mode,float flySpeed){}

    static void seed(Path root,Map<LoginPackets.Profile,SavedActor> profiles)throws Exception{
        SavedWorldStartTest.setUp(root);addTerrain(root);
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var names=VanillaWorldRegistries.v26_4_1();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates().size(),0);
        palette.set(0,0,0,1);
        var stone=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates(),palette);
        var chunk=ChunkNbtDocument.createFull(EDGE,0).withSection(stone);
        var tags=new LinkedHashMap<>(chunk.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
        try(var file=AnvilRegionFile.open(root.resolve("dimensions/fixture/deep/region"),EDGE.regionX(),EDGE.regionZ(),true)){
            file.write(EDGE,NbtCodec.writeNamed(new Named("",new CompoundTag(tags))),AnvilCompression.DEFLATE);
        }
        for(var entry:profiles.entrySet()){
            var actor=entry.getValue();
            saves.save(entry.getKey().id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of(
                    "playerGameType",new IntTag(actor.mode().ordinal()),"SelectedItemSlot",new IntTag(5),"PortalCooldown",new IntTag(9),
                    "abilities",new CompoundTag(Map.of("flySpeed",new FloatTag(actor.flySpeed()))))),DIMENSION,
                    new Position(ORIGIN.x(),ORIGIN.y(),ORIGIN.z()),LOOK));
        }
    }

    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Saved client-options TCP fixture skipped: requires verified local registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        Path root=Files.createTempDirectory("calcite-saved-client-options");
        try{
            var creative=new SavedActor(PlayJoinPackets.GameMode.CREATIVE,.05f);
            seed(root,Map.of(A,creative,B,creative));
            var baseline=bytesByRelativePath(root);
            run(root,registry);
            checkSavedBytes(root,baseline);
            System.out.println("Saved Play options: two encrypted peers, native hat/skin/hand, delayed exact viewport forget order, forced view and malformed sender isolation.");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var quitting=new AtomicBoolean();
        var time=new AtomicLong();
        var disk=feed(root);
        byte[] expectedEdge=disk.read(EDGE).orElseThrow().encode();
        try(var world=SavedWorldStart.open(root);var server=new ServerSocket();var socketA=new Socket();var socketB=new Socket();
            var coordinator=Executors.newSingleThreadExecutor();var network=Executors.newVirtualThreadPerTaskExecutor();
            var storage=Executors.newFixedThreadPool(2)){
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));
            server.setSoTimeout(11000);
            var audience=new PlayOptionsAudience();
            var a=new Peer(world,registry,disk,audience,A,B,301,false);
            var b=new Peer(world,registry,disk,audience,B,A,302,true);
            var owner=coordinator.submit(()->{
                try{while(!quitting.get()){
                    long now=time.get();
                    a.tick(now);b.tick(now);
                    Thread.sleep(2);
                }}finally{
                    for(var p:List.of(a,b)){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}
                }
                return null;
            });
            try{
                var netA=network.submit(()->a.accept(server,storage));
                var clientA=start(socketA,server,a,expectedEdge);
                var netB=network.submit(()->b.accept(server,storage));
                var clientB=start(socketB,server,b,expectedEdge);
                until(()->a.afterTick.get()!=null&&a.afterTick.get().edgeSent()&&b.afterTick.get()!=null&&b.afterTick.get().edgeSent());
                equal(a.afterTick.get().radius(),4);equal(b.afterTick.get().radius(),4);

                var askA=settings(-128,63,true);
                var askB=settings(-4,127,false);
                clientA.send(PlayClientInformationPacket.write(askA));
                clientB.send(PlayClientInformationPacket.write(askB));
                until(()->a.afterTick.get().settings().equals(askA)&&b.afterTick.get().settings().equals(askB));
                equal(a.beforeTrack.get(),new Notice(askA,4,true));
                equal(b.beforeTrack.get(),new Notice(askB,4,true));
                equal(a.afterTick.get(),new Notice(askA,2,false));
                equal(b.afterTick.get(),new Notice(askB,4,true));
                equal(a.checked.get(),1);equal(b.checked.get(),1);

                // A fixed coordinator deadline is a clean stream separator, no partial frame/timeouts.
                time.set(15_000);
                var changeA=endAtKeepAlive(clientA);
                var changeB=endAtKeepAlive(clientB);
                require(Arrays.equals(changeA.getFirst(),HAT_A),"native HAT action is first");
                require(Arrays.equals(changeA.getLast(),METADATA_A),"native dirty skin and hand flush follows chunk tracking");
                equal(changeA.size(),70);equal(changeB.size(),1);
                require(Arrays.equals(changeB.getFirst(),HAT_A),"other tab sees A's trusted UUID but never A's entity metadata or view packets");
                var forgot=new ArrayList<ChunkPos>();
                for(var packet:changeA.subList(1,changeA.size()-1)){
                    equal(name(packet),FORGET);
                    var r=new PacketReader(packet);r.varInt();forgot.add(ChunkPos.unpack(r.i64()));r.finish();
                }
                var old=new PlayerChunkView.View(CENTER,4);
                var next=new PlayerChunkView.View(CENTER,2);
                equal(forgot,old.chunks().stream().filter(p->!next.sees(p)).toList());
                require(forgot.contains(EDGE)&&!forgot.contains(CENTER),"sent edge retired; attached chunk retained");

                byte[] forged=PlayClientInformationPacket.write(settings(127,255,false));
                clientA.send(new PacketWriter().raw(forged).uuid(B.id()).toByteArray());
                until(()->a.close.get()!=null);
                equal(a.close.get().reason(),BoundedPlayTranscript.CloseReason.REJECTED_PACKET);
                equal(a.beforeTrack.get(),new Notice(askA,4,true));
                equal(b.beforeTrack.get(),new Notice(askB,4,true));
                equal(a.afterTick.get(),new Notice(askA,2,false));
                equal(b.afterTick.get(),new Notice(askB,4,true));

                // B remains independently live and can change its own skin without reviving A's lease.
                var secondB=settings(-4,63,true);
                clientB.send(PlayClientInformationPacket.write(secondB));
                byte[] tab=clientB.read();equal(name(tab),HAT);
                var update=PlayPlayerListPacket.readUpdate(tab);equal(update.actions(),PlayPlayerListPacket.HAT);
                equal(update.entries().getFirst().id(),B.id());require(!update.entries().getFirst().hat(),"B's hat not hidden");
                byte[] data=clientB.read();equal(name(data),METADATA);
                equal(PlayEntityMetadata.read(data),new PlayEntityMetadata.Update(302,List.of(
                        new PlayEntityMetadata.Field(15,new PlayEntityMetadata.IntegerField(42,0)),
                        new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Tiny((byte)63)))));
                until(()->b.afterTick.get().settings().equals(secondB));
                equal(b.afterTick.get(),new Notice(secondB,4,true));
                socketB.shutdownOutput();
                until(()->b.close.get()!=null);
                equal(b.close.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                equal(netB.get(6,TimeUnit.SECONDS).profile(),B);
                try{netA.get(6,TimeUnit.SECONDS);throw new AssertionError("bad A request returned success");}
                catch(ExecutionException bad){require(bad.getCause() instanceof ProtocolException,"only malformed connection failed");}
            }finally{
                quitting.set(true);
                owner.get(8,TimeUnit.SECONDS);
            }
        }
    }

    private static Client start(Socket socket,ServerSocket server,Peer peer,byte[] expectedEdge)throws Exception{
        return start(socket,server,peer,expectedEdge,PlayJoinPackets.GameMode.CREATIVE);
    }

    static Client start(Socket socket,ServerSocket server,Peer peer,byte[] expectedEdge,PlayJoinPackets.GameMode mode)throws Exception{
        socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(),server.getLocalPort()),10000);
        socket.setSoTimeout(11000);
        var client=new Client(socket);
        client.configure(peer.profile,server.getLocalPort(),peer.other.id(),peer.loginSession);
        client.send(ConfigurationPackets.writeClientInformation(peer.initial));
        equal(PacketRegistry.name(MinecraftProtocol.State.CONFIGURATION,CLIENTBOUND,new PacketReader(client.read()).varInt()),"finish_configuration");
        client.send(ConfigurationPackets.acceptedFinish());
        var teleport=readJoin(client,peer.profile,peer.entity,ORIGIN,mode);
        ack(client,teleport);
        client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        var positions=new HashSet<ChunkPos>();
        while(positions.size()<2){
            PlayWorldPackets.readBatchStart(client.read());
            var body=client.read();
            int count=0;
            for(;name(body).equals("level_chunk_with_light");body=client.read()){
                var chunk=ChunkPacket.decode(body);
                require(positions.add(chunk.position()),"unexpected duplicate initial chunk");
                if(chunk.position().equals(EDGE))require(Arrays.equals(body,expectedEdge),"received actual saved edge bytes");
                count++;
            }
            equal(PlayWorldPackets.readBatchFinish(body),count);
            client.send(PlayWorldPackets.writeBatchAcknowledged(16f));
        }
        equal(positions,Set.of(CENTER,EDGE));
        return client;
    }

    static String name(byte[] packet)throws IOException{
        return PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(packet).varInt());
    }
    static List<byte[]> endAtKeepAlive(Client client)throws IOException{
        var found=new ArrayList<byte[]>();
        for(int i=0;i<128;i++){
            var body=client.read();
            if(name(body).equals("keep_alive")){
                long nonce=ConnectionPackets.readKeepAlive(PLAY,CLIENTBOUND,body);
                client.send(ConnectionPackets.keepAlive(PLAY,SERVERBOUND,nonce));
                return List.copyOf(found);
            }
            found.add(body);
        }
        throw new AssertionError("no end-of-owner-window keep alive");
    }
}
