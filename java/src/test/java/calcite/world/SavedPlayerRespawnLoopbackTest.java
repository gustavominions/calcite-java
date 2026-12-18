package calcite.world;

import calcite.game.*;
import calcite.runtime.*;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.world.SavedRealmTransferTest.*;
import static calcite.world.SavedWorldTcpAdmissionTest.bytesByRelativePath;
import static calcite.world.SavedWorldTcpAdmissionTest.checkSavedBytes;

public final class SavedPlayerRespawnLoopbackTest {
    private static final String DEEP="fixture:deep", SURFACE="minecraft:overworld";
    private static final BlockPos OLD_FEET=new BlockPos(-1,64,-1), NEW_FEET=new BlockPos(8,64,8);
    private static final Vec3 A_OLD=new Vec3(-.5,64,-.5), B_OLD=new Vec3(-.5,64,-2.5),
            NEW=new Vec3(8.5,64,8.5), MOVED=new Vec3(8.5,64,8.625);
    private static final List<String> ORDER=List.of("player_abilities","respawn","player_position","set_default_spawn_position",
            "change_difficulty","set_experience","post_effects","initialize_border","set_time","set_default_spawn_position",
            "game_event","ticking_state","ticking_step","entity_event","commands","set_chunk_cache_center","container_set_content","set_health");
    private enum Bed { NONE, OPEN_SECOND_OFFSET, BLOCKED }
    private record Actor(LoginPackets.Profile profile,int id,Vec3 origin,boolean canRespawn,String realm,BlockPos feet){}
    private static final Actor A=new Actor(new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of()),551,A_OLD,true,DEEP,OLD_FEET);
    private static final Actor B=new Actor(new LoginPackets.Profile(new UUID(501,72),"SecondPlayer",List.of()),552,B_OLD,false,DEEP,OLD_FEET);
    private static final Actor LOCAL_A=new Actor(A.profile(),A.id(),new Vec3(8.25,64,8.5),true,SURFACE,NEW_FEET);
    private static final Actor LOCAL_B=new Actor(B.profile(),B.id(),new Vec3(8.5,64,9.5),false,SURFACE,NEW_FEET);
    private static final UUID CLAIM=new UUID(22,379);
    private record Prepared(SavedWorldStart.Prepared admission,SavedWorldStart.Landing initial,SavedWorldStart.WorldRespawn respawn){}
    private record Graphs(int deepMembers,int surfaceMembers,int deepHolders,int surfaceHolders,SavedDistanceOwner.Levels deep,SavedDistanceOwner.Levels surface){}
    private static final class Coordinator {
        SavedDistanceOwner deep,surface;
        final ChunkPos source;
        Coordinator(ChunkPos source){this.source=source;}
        final AtomicInteger constructionDraws=new AtomicInteger();
        final AtomicReference<Graphs> latest=new AtomicReference<>();
        void settle(){
            if(deep==null)return;
            deep.settleBetweenTicks();if(deep.members()==0)deep.reclaimUnloaded();
            if(surface==null)return;
            if(surface!=deep){
                surface.settleBetweenTicks();if(surface.members()==0)surface.reclaimUnloaded();
            }
            latest.set(new Graphs(deep.members(),surface.members(),deep.holders(),surface.holders(),
                    deep.levels(source),surface.levels(NEW_FEET.chunk())));
        }
    }
    private static final class Host implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final SavedWorldStart world;
        final PinnedVanillaRegistrySnapshot registry;
        final Coordinator owner;
        final Actor actor;
        final AtomicReference<Prepared> saved=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> current=new AtomicReference<>(), firstNew=new AtomicReference<>();
        final AtomicReference<BoundedPlayTranscript.CloseInfo> closed=new AtomicReference<>();
        final AtomicInteger admissions=new AtomicInteger(),opens=new AtomicInteger();
        final AtomicBoolean death=new AtomicBoolean(),markedDead=new AtomicBoolean();
        AuthoritativeMovement motion;
        PlayerPlacement.Join joined;
        volatile PlaySavedRealmTransfer.Anchor initialRealm;
        volatile PlayPreChunkJoin tail;
        private Thread tick;
        Host(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Coordinator owner,Actor actor){
            this.world=world;this.registry=registry;this.owner=owner;this.actor=actor;
        }
        void check(){if(tick==null)tick=Thread.currentThread();equal(Thread.currentThread(),tick);}
        public PlayerPlacement begin(Result verified)throws IOException{
            check();equal(verified.profile(),actor.profile());return saved.get().admission().begin(verified,()->17);
        }
        public void recheckAdmission(Result verified){check();equal(verified.profile(),actor.profile());}
        public int nextEntityId(){check();equal(admissions.incrementAndGet(),1);return actor.id();}
        private CommandTreePacket.Tree commands(){
            return new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0);
        }
        public PlayJoinBootstrap.Bootstrap bootstrap(Result verified,PlayerPlacement.Join join)throws IOException{
            check();equal(join.mode(),PlayJoinPackets.GameMode.SURVIVAL);equal(join.dimension(),actor.realm());joined=join;
            var p=join.position();equal(new Vec3(p.x(),p.y(),p.z()),actor.origin());
            var angles=new AuthoritativeMovement.Angles(join.rotation().yaw(),join.rotation().pitch());
            motion=new AuthoritativeMovement(saved.get().initial().collision(),actor.origin(),angles);
            var warp=motion.teleport(actor.origin(),angles);
            var prefix=saved.get().admission().prefix(registry,verified,join,20,2,2,false);
            var me=new PlayPlayerListPacket.Entry(verified.profile().id(),verified.profile().name(),verified.profile().properties(),Optional.empty(),
                    join.mode(),true,0,Optional.empty(),0,true);
            var empty=PlayLevelInfoPackets.Stack.empty();
            tail=new PlayPreChunkJoin(List.of(),me,world.border(),world.time(registry),world.worldSpawn(),List.of(),
                    new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(join.chunk().x(),join.chunk().z()),List.of(),
                    new PlayLevelInfoPackets.Content(0,1,Collections.nCopies(46,empty),empty));
            var tab=new PlayRecipePackets.BookTab(false,false);
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(join.entityId(),(byte)24),commands(),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp)),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("Saved respawn fixture"),Optional.empty()));
        }
        public BoundedPlayTranscript.Session open(Result auth)throws IOException{
            check();equal(opens.incrementAndGet(),1);var prep=saved.get();
            var anchor=prep.admission().realmAnchor(auth,joined);initialRealm=anchor;
            SavedDistanceOwner.Member member;
            if(owner.deep==null){
                owner.deep=new SavedDistanceOwner(prep.admission(),joined,2,2,true);member=owner.deep.member();
            }else member=owner.deep.member(prep.admission(),joined);
            var sourcePacket=prep.admission().packet(actor.feet().chunk()).orElseThrow();
            var source=new SavedChunkViewSource(c->c.equals(actor.feet().chunk())?Optional.of(sourcePacket):Optional.empty(),1);
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            PlaySavedRespawn route=null;
            if(actor.canRespawn()){
                owner.surface=actor.realm().equals(SURFACE)?owner.deep:new SavedDistanceOwner(prep.respawn().landing(),2,2,true);
                route=new PlaySavedRespawn(prep.respawn(),registry,joined.previousMode(),commands(),0,2,
                        ()->{check();return 811+owner.constructionDraws.incrementAndGet();},owner.surface);
            }
            return new BoundedPlayTranscript.Session(new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                    view,source,2,1,motion.snapshot(),(verified,response)->{
                        check();equal(verified.profile(),actor.profile());var s=response.snapshot();current.set(s);
                        if(markedDead.get()&&s.profile().body().alive())firstNew.compareAndSet(null,s);
                    },null,null,null,null,anchor,member,route);
        }
        public void closed(Result verified,BoundedPlayTranscript.CloseInfo end){
            check();equal(verified.profile(),actor.profile());require(closed.compareAndSet(null,end),"duplicate close");
        }
        void markDeathFromOwner(){
            if(!death.compareAndSet(true,false))return;
            check();require(actor.canRespawn()&&motion.snapshot().profile().body().alive(),"invalid fixture death");
            // This fixture applies the owner-side authoritative death state, not a fabricated combat simulation or client authority.
            var old=motion.snapshot().profile();var body=old.body();
            motion.profile(new AuthoritativeMovement.Profile(old.mode(),old.abilities(),new AuthoritativeMovement.Posture(false,true,false,false,false),
                    new AuthoritativeMovement.Body(body.pose(),body.scale(),body.stepHeight(),false,false,false,false,0,body.gravity(),false)));
            markedDead.set(true);
        }
    }
    private static final class Peer {
        final Host host;
        final BoundedPlayTranscript play;
        final ConfigSpawnBridge bridge;
        final LoginConfigurationSession login;
        final UUID nonce;
        final AtomicInteger auths=new AtomicInteger();
        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Coordinator coordinator,Actor actor)throws IOException{
            host=new Host(world,registry,coordinator,actor);nonce=new UUID(654,actor.id());
            play=new BoundedPlayTranscript(host,24,4,Duration.ofSeconds(4));bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(8));
            login=new LoginConfigurationSession((name,digest,ip)->{
                require(ip.isLoopbackAddress()&&name.equals(actor.profile().name())&&digest.matches("[0-9A-V]{40}"),"fixture verifier");
                auths.incrementAndGet();return Optional.of(actor.profile());
            },world.configuration(registry,"ordinary-saved-respawn"),nonce,32,true);
        }
        Result accept(ServerSocket listener,ExecutorService disk)throws Exception{
            try(var peer=listener.accept()){
                peer.setSoTimeout(12000);var in=peer.getInputStream();
                equal(MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in)).intent(),MinecraftProtocol.Intent.LOGIN);
                return login.runWithPlayConversation(in,peer.getOutputStream(),peer.getInetAddress(),r->{
                    try {
                        host.saved.set(disk.submit(()->new Prepared(host.world.prepare(r),host.world.prepareLanding(r,host.actor.realm(),host.actor.feet()),
                                host.actor.canRespawn()?host.world.prepareWorldRespawn(r):null)).get(10,TimeUnit.SECONDS));
                    }catch(ExecutionException failed){throw new IOException("respawn saved terrain not ready",failed.getCause());}
                    catch(TimeoutException timedOut){throw new IOException("respawn prepare timeout",timedOut);}
                    catch(InterruptedException aborted){Thread.currentThread().interrupt();throw new InterruptedIOException();}
                    var taken=bridge.prepare(r);
                    return new LoginConfigurationSession.PreparedSpawn(){
                        public PlayJoinBootstrap.Bootstrap admit(Result checked)throws IOException{return taken.admit(checked);}
                        public Optional<PlayPreChunkJoin> preChunkTail(Result checked){equal(checked.profile(),host.actor.profile());return Optional.of(host.tail);}
                        public void close()throws IOException{taken.close();}
                    };
                },(verified,channel)->play.run(verified,new BoundedPlayTranscript.PacketChannel(){
                    public byte[] receive()throws IOException{return channel.receive();}
                    public void send(byte[] body)throws IOException{channel.send(body);}
                    public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                }));
            }
        }
        record ClientJoin(SavedWorldTcpAdmissionTest.Client client,PlayJoinBootstrap.PlayerPosition warp){}
        ClientJoin start(Socket socket,ServerSocket listener,byte[] old)throws Exception{
            socket.connect(listener.getLocalSocketAddress(),5000);socket.setSoTimeout(10000);
            var c=new SavedWorldTcpAdmissionTest.Client(socket);c.configure(host.actor.profile(),listener.getLocalPort(),CLAIM,nonce);
            require(Arrays.equals(c.read(),ConfigurationPackets.finish()),"readiness before finish");
            equal(host.admissions.get(),0);c.send(ConfigurationPackets.acceptedFinish());
            PlayJoinBootstrap.PlayerPosition warp=null;
            for(String name:SavedWorldTcpAdmissionTest.PLAY_ORDER){
                byte[] p=c.read();equal(packetName(p),name);
                if(name.equals("login")){
                    var read=PlayJoinPackets.readLogin(p);equal(read.entityId(),host.actor.id());equal(read.spawn().dimension(),host.actor.realm());
                }
                if(name.equals("player_position"))warp=PlayJoinBootstrap.readPosition(p);
            }
            require(warp!=null,"initial teleport");equal(pos(warp),host.actor.origin());
            equal(verifyBatch(c,old),1);ack(c,warp);c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            waitFor(()->host.current.get()!=null&&host.current.get().loaded()&&!host.current.get().awaitingTeleport());
            return new ClientJoin(c,warp);
        }
    }

    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Saved respawn fixture skipped: requires pinned official local registries");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        fixture(registry,A,B,false,Bed.NONE);
        System.out.println("Ordinary saved respawn: two real encrypted peers, owner gates dead survival state, unchanged principal/network ID, fresh saved target ACK and real Anvil, no writes");
    }
    static void sameRealmFixtures(PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(registry,LOCAL_A,LOCAL_B,false,Bed.NONE);
        fixture(registry,LOCAL_A,LOCAL_B,true,Bed.NONE);
    }
    static void bedFixtures(PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(registry,A,B,false,Bed.OPEN_SECOND_OFFSET);
        fixture(registry,A,B,false,Bed.BLOCKED);
    }
    private static void fixture(PinnedVanillaRegistrySnapshot registry,Actor first,Actor other,boolean earlyCredit,Bed bed)throws Exception{
        var root=Files.createTempDirectory("calcite-saved-respawn-");
        try{
            SavedWorldStartTest.setUp(root);plantWall(root);supportSurvivalPlayers(root);
            if(first.realm().equals(SURFACE))supportLocalPeer(root);
            if(bed!=Bed.NONE)prepareBed(root,bed==Bed.BLOCKED);
            var level=LevelDatFile.readCurrent(root);
            LevelDatFile.saveCurrent(root,new LevelData(level.name(),0,new LevelData.Difficulty("hard",false,true),false,level.time(),level.spawn(),
                    level.initialized(),level.brands(),level.modded(),level.removedFeatures(),level.versionHistory(),level.player(),level.packs(),level.features()),20001);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var actor:List.of(first,other)){
                var tags=new LinkedHashMap<String,NbtCodec.Tag>(Map.of("playerGameType",new NbtCodec.IntTag(0),
                        "SelectedItemSlot",new NbtCodec.IntTag(5),"PortalCooldown",new NbtCodec.IntTag(9)));
                if(actor==first&&bed!=Bed.NONE)tags.put("respawn",savedBed(false));
                saves.save(actor.profile().id(),PlayerSaveFiles.withPose(new NbtCodec.CompoundTag(tags),actor.realm(),
                        new Position(actor.origin().x(),actor.origin().y(),actor.origin().z()),new Rotation(-45,12)));
            }
            if(bed!=Bed.NONE)saves.save(CLAIM,PlayerSaveFiles.withPose(new NbtCodec.CompoundTag(Map.of("respawn",savedBed(true))),
                    SURFACE,new Position(8.5,64,8.5),new Rotation(11,1)));
            var stocked=new LoginPackets.Profile(new UUID(501,404),"Stocked",List.of());
            saves.save(stocked.id(),PlayerSaveFiles.withPose(new NbtCodec.CompoundTag(Map.of("Inventory",
                    new NbtCodec.ListTag(10,List.of(new NbtCodec.CompoundTag(Map.of("Slot",new NbtCodec.ByteTag((byte)0),
                            "id",new NbtCodec.StringTag("minecraft:stone"),"count",new NbtCodec.IntTag(1))))))),
                    DEEP,new Position(-.5,64,-.5),new Rotation(-45,12)));
            var before=bytesByRelativePath(root);
            try(var locked=SavedWorldStart.open(root)){
                var r=new Result(stocked,ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
                try{locked.prepareWorldRespawn(r);throw new AssertionError("unsupported stocked respawn accepted");}
                catch(IOException refused){require(refused.getMessage().contains("discard nonempty gameplay data"),"unrelated stocked denial");}
            }
            run(root,registry,first,other,earlyCredit,bed);
            checkSavedBytes(root,before);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void supportSurvivalPlayers(Path root)throws IOException{
        var at=OLD_FEET.chunk();
        var dir=root.resolve("dimensions/fixture/deep/region");
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var region=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();
            var f=doc.section(3).orElseThrow();
            var blocks=f.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            blocks.set(15,15,15,1);blocks.set(15,15,13,1);
            doc.withSection(f.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks)).writeTo(region,AnvilCompression.DEFLATE,78);
        }
    }
    private static void supportLocalPeer(Path root)throws IOException{
        var at=NEW_FEET.chunk();var states=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var region=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();var f=doc.section(3).orElseThrow();
            var blocks=f.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            blocks.set(8,15,9,1);
            doc.withSection(f.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks)).writeTo(region,AnvilCompression.DEFLATE,78);
        }
    }
    private static void quiet(Socket socket,SavedWorldTcpAdmissionTest.Client client,String error)throws IOException{
        socket.setSoTimeout(120);
        try{client.read();throw new AssertionError(error);}
        catch(SocketTimeoutException ignored){}finally{socket.setSoTimeout(10000);}
    }
    private static NbtCodec.CompoundTag savedBed(boolean forced){
        return new NbtCodec.CompoundTag(Map.of("dimension",new NbtCodec.StringTag(SURFACE),"pos",new NbtCodec.IntArrayTag(new int[]{10,64,10}),
                "yaw",new NbtCodec.FloatTag(0),"pitch",new NbtCodec.FloatTag(0),"forced",new NbtCodec.ByteTag((byte)(forced?1:0))));
    }
    private static void prepareBed(Path root,boolean blocked)throws IOException{
        var at=NEW_FEET.chunk();var registry=VanillaWorldRegistries.v26_4_1();var states=registry.blockStates();
        int head=BlockStateSyntax.parse(registry,"minecraft:red_bed[facing=north,part=head,occupied=false]",false).state();
        int foot=BlockStateSyntax.parse(registry,"minecraft:red_bed[facing=north,part=foot,occupied=false]",false).state();
        try(var region=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();var f=doc.section(3).orElseThrow();
            var floor=f.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            var above=doc.section(4).orElseThrow();
            var map=above.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            for(int x=9;x<=11;x++)for(int z=9;z<=12;z++){
                floor.set(x,15,z,1);
                if(blocked){
                    map.set(x,0,z,1);map.set(x,1,z,1);map.set(x,2,z,1);
                }
            }
            map.set(10,0,10,head);map.set(10,0,11,foot);
            map.set(11,0,10,1);map.set(11,1,10,1); // preferred first east offset is blocked in both cases
            doc.withSection(f.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor))
                    .withSection(above.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,map)).writeTo(region,AnvilCompression.DEFLATE,79);
        }
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Actor first,Actor other,boolean earlyCredit,Bed bed)throws Exception{
        boolean same=first.realm().equals(SURFACE);
        var landing=bed==Bed.OPEN_SECOND_OFFSET?new Vec3(11.5,64,11.5):NEW;
        var walked=bed==Bed.OPEN_SECOND_OFFSET?new Vec3(11.5,64,11.625):MOVED;
        var order=new ArrayList<>(ORDER);
        if(bed==Bed.BLOCKED)order.add(1,"game_event");
        List<String> nativeBodies;
        String resource=switch(bed){
            case OPEN_SECOND_OFFSET -> "/saved-respawn-bed-779.hex";
            case BLOCKED -> "/saved-respawn-bed-blocked-779.hex";
            case NONE -> same?"/saved-respawn-same-779.hex":"/saved-respawn-779.hex";
        };
        try(var in=Objects.requireNonNull(SavedPlayerRespawnLoopbackTest.class.getResourceAsStream(resource))){
            nativeBodies=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        equal(nativeBodies.size(),order.size());
        var before=feed(root,first.realm()).read(first.feet().chunk()).orElseThrow().encode();
        var dest=feed(root,SURFACE).read(NEW_FEET.chunk()).orElseThrow().encode();
        var state=new Coordinator(first.feet().chunk());var stop=new AtomicBoolean();
        try(var world=SavedWorldStart.open(root);var listener=new ServerSocket();var socketA=new Socket();var socketB=new Socket();
            var reader=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();var tick=Executors.newSingleThreadExecutor()){
            var a=new Peer(world,registry,state,first);var b=new Peer(world,registry,state,other);var peers=List.of(a,b);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(10000);
            var coordinator=tick.submit(()->{
                try{
                    while(!stop.get()){
                        for(var p:peers){p.bridge.tick();p.host.markDeathFromOwner();p.play.tick(System.nanoTime()/1_000_000);}
                        state.settle();Thread.sleep(2);
                    }
                }finally{
                    for(var p:peers){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}
                    state.settle();
                }
                return null;
            });
            try{
                var acceptingA=reader.submit(()->a.accept(listener,storage));
                var clientA=a.start(socketA,listener,before);
                var acceptingB=reader.submit(()->b.accept(listener,storage));
                var clientB=b.start(socketB,listener,before);
                waitFor(()->state.latest.get()!=null&&state.latest.get().deepMembers()==2);
                var initial=state.latest.get();
                equal(initial.surfaceMembers(),same?2:0);equal(initial.surfaceHolders(),same?initial.deepHolders():0);
                int firstTick=a.host.current.get().tick();
                var retry=PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.PERFORM_RESPAWN);
                clientA.client().send(retry);
                waitFor(()->a.host.current.get().tick()>firstTick+4);
                equal(state.constructionDraws.get(),0);equal(state.latest.get(),initial);
                a.host.death.set(true);
                waitFor(()->!a.host.current.get().profile().body().alive()&&a.host.current.get().profile().posture().waitingForRespawn());
                clientA.client().send(retry);clientA.client().send(retry);
                PlayJoinBootstrap.PlayerPosition arrival=null;
                for(int i=0;i<order.size();i++){
                    String name=order.get(i);var p=clientA.client().read();equal(packetName(p),name);
                    String actual=HexFormat.of().formatHex(p);
                    require(actual.equals(nativeBodies.get(i)),"native "+name+" respawn body: "+actual+" != "+nativeBodies.get(i));
                    switch(name){
                        case "respawn" -> {
                            var m=PlayRespawnPackets.readRespawn(p);
                            equal(m.dataToKeep(),0);equal(m.spawn().dimension(),SURFACE);equal(m.spawn().dimensionType(),0);
                            equal(m.spawn().portalCooldown(),0);equal(m.spawn().lastDeath(),Optional.of(new PlayJoinPackets.GlobalPos(first.realm(),first.feet())));
                        }
                        case "player_position" -> {
                            arrival=PlayJoinBootstrap.readPosition(p);
                            equal(pos(arrival),landing);equal(arrival.teleportId(),clientA.warp().teleportId()+1);
                            if(bed==Bed.OPEN_SECOND_OFFSET){
                                require(Math.abs(arrival.yaw()-135F)<.01,"bed angle did not turn toward the head");equal(arrival.pitch(),0F);
                            }else {equal(arrival.yaw(),91F);equal(arrival.pitch(),2F);}
                            equal(arrival.relativeFlags(),0);
                        }
                        case "entity_event" -> equal(PlayJoinBootstrap.readEntityEvent(p).entityId(),first.id());
                        case "set_experience" -> equal(PlayRespawnPackets.readExperience(p),new PlayRespawnPackets.Experience(0,0,0));
                        case "container_set_content" -> {
                            var content=PlayLevelInfoPackets.readContent(p);equal(content.state(),1);
                            require(content.slots().stream().allMatch(PlayLevelInfoPackets.Stack.empty()::equals),"death menu contains old inventory");
                        }
                        case "set_health" -> equal(PlayRespawnPackets.readHealth(p),new PlayRespawnPackets.Health(20,20,5));
                        default -> { }
                    }
                }
                require(arrival!=null,"fresh respawn teleport absent");
                waitFor(()->state.latest.get().surfaceMembers()==(same?2:1)&&state.latest.get().surface().loading()==31);
                equal(state.latest.get().deepMembers(),same?2:1);
                if(same)equal(state.latest.get(),initial);
                equal(state.latest.get().deep(),initial.deep());
                equal(state.constructionDraws.get(),1);
                waitFor(()->a.host.firstNew.get()!=null);
                require(!a.host.firstNew.get().loaded()&&a.host.firstNew.get().awaitingTeleport(),"new client load gate not reset");
                ack(clientA.client(),clientA.warp());move(clientA.client(),first.origin(),80,9);
                if(same&&earlyCredit)clientA.client().send(PlayWorldPackets.writeBatchAcknowledged(30));
                int awaiting=a.host.current.get().tick();
                waitFor(()->a.host.current.get().tick()>awaiting+4);
                equal(a.host.current.get().position(),landing);require(a.host.current.get().awaitingTeleport(),"old ACK affected new life");
                quiet(socketA,clientA.client(),"destination read before real ACK");
                clientB.client().send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(21,4,1)));
                clientB.client().send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                waitFor(()->b.host.current.get().facing().yaw()==21);
                ack(clientA.client(),arrival);
                if(same&&!earlyCredit){
                    waitFor(()->!a.host.current.get().awaitingTeleport());
                    quiet(socketA,clientA.client(),"same-realm respawn reset its outstanding prior batch debt");
                    clientA.client().send(PlayWorldPackets.writeBatchAcknowledged(30));
                }
                require(verifyBatch(clientA.client(),dest)>=1,"no destination Anvil batch");
                clientA.client().send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                move(clientA.client(),walked,54,7);
                waitFor(()->a.host.current.get().position().equals(walked));
                equal(b.host.current.get().position(),other.origin());
                clientA.client().send(retry); // duplicate while alive returns without new entity allocation
                socketA.shutdownOutput();equal(acceptingA.get(10,TimeUnit.SECONDS).profile(),first.profile());
                waitFor(()->same?state.latest.get().surfaceMembers()==1:state.latest.get().surfaceHolders()==0);
                equal(state.latest.get().deep(),initial.deep());equal(state.latest.get().deepMembers(),1);
                var after=a.host.closed.get().savedRealm().orElseThrow();
                equal(after.dimension(),SURFACE);
                require(after!=a.host.initialRealm&&after.sameAdmission(a.host.initialRealm),"old life anchor did not retire");
                require(b.play.connected()&&b.host.closed.get()==null,"other authenticated peer was closed");
                equal(state.constructionDraws.get(),1);
                socketB.shutdownOutput();equal(acceptingB.get(10,TimeUnit.SECONDS).profile(),other.profile());
                waitFor(()->state.latest.get().deepHolders()==0);
                for(var peer:peers){equal(peer.auths.get(),1);equal(peer.host.opens.get(),1);equal(peer.host.admissions.get(),1);}
            }finally{stop.set(true);coordinator.get(8,TimeUnit.SECONDS);}
        }
    }
}
