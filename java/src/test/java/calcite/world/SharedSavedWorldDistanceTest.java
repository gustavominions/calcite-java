package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.ChunkDistanceManager.EntityReadiness;
import calcite.game.Vec3;
import calcite.game.PlayerPose;
import calcite.game.PlayMotionBinding;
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
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class SharedSavedWorldDistanceTest {
    private record Profile(LoginPackets.Profile verified,int entity,Vec3 origin) {}
    private static final Profile A=new Profile(new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of()),301,SAVED);
    private static final Profile B=new Profile(new LoginPackets.Profile(new UUID(501,177),"SecondPlayer",List.of()),302,new Vec3(-.5,64,-2.5));
    private static final ChunkPos NEW_CENTER=new ChunkPos(0,-1), PROBE=new ChunkPos(2,-1);
    private static final Vec3 B_MOVED=new Vec3(.25,64,-2.5), UNDER_CEILING=new Vec3(-.5,64,-1.5);
    private static final UUID CLAIMED=new UUID(2934,889);
    private static final PlayLevelInfoPackets.Border LOCAL_BORDER=
            new PlayLevelInfoPackets.Border(-10.45,-3,20,20,0,29_999_984,6,260);
    private static final Vec3 EDGE_CLEAR=new Vec3(-.36,64,-.5), THROUGH_BORDER=new Vec3(.6,64,-.5),
            RETAINED_PEER_MOVE=new Vec3(-.61,64,-2.5);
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
    private enum Reload { OFF, PINNED, CUSTOM, WRONG_REALM }
    private record Connection(Result auth) {}

    private static final class Watchdog {
        static final long START=100_000,FIRST=115_000,SECOND=130_000;
        final boolean wrongEcho;
        final AtomicLong now=new AtomicLong(START),visited=new AtomicLong(),pauseAt=new AtomicLong(Long.MIN_VALUE);
        Watchdog(boolean wrongEcho){this.wrongEcho=wrongEcho;}
        boolean paused(){return visited.get()==now.get()&&now.get()==pauseAt.get();}
        void advance(long point)throws Exception{
            require(point>=now.get(),"fixture owner clock regressed");now.set(point);
            until(()->visited.get()==point);
        }
        void release(){pauseAt.set(Long.MIN_VALUE);}
    }

    private static final class Peer {
        final Headless host;
        final BoundedPlayTranscript play;
        final ConfigSpawnBridge bridge;
        final SavedWorldStart saved;
        final LoginConfigurationSession session;
        final Profile profile;
        final UUID nonce;
        final LoginConfigurationSession.Configuration reloadConfig;
        final Reload reload;
        final AtomicBoolean reloadRequested=new AtomicBoolean();
        final AtomicReference<Boolean> reloadAccepted=new AtomicReference<>();
        final AtomicReference<Result> changedOptions=new AtomicReference<>();
        final AtomicReference<PlayJoinBootstrap.PlayerPosition> originalWarp=new AtomicReference<>();
        final AtomicInteger authenticates=new AtomicInteger();

        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,WorldOwner owner,Profile profile,Reload reload)throws IOException{
            saved=world;this.profile=profile;this.reload=reload;nonce=new UUID(222,profile.entity());
            host=new Headless(saved,registry,profile.verified(),null,owner::enter,profile.entity(),profile.origin());
            bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(8));
            play=new BoundedPlayTranscript(host,24,4,Duration.ofSeconds(4));
            reloadConfig=reload==Reload.OFF?null:reload==Reload.CUSTOM?
                    new LoginConfigurationSession.Configuration("custom",List.of("minecraft:vanilla"),List.of(),List.of(),List.of()):
                    saved.configuration(registry,"distance-registry-reentry-fixture");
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
                    try{host.ready.set(storage.submit(()->new Ready(saved.prepare(r),host.usesPreparedMotion()?null:collision(root))).get(10,TimeUnit.SECONDS));}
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
                },plan(channel,r)));
                return new Connection(result);
            }
        }
        private PlayRegistryResume plan(LoginConfigurationSession.ActivePlayChannel channel,Result admitted){
            if(reloadConfig==null)return null;
            var machine=channel.bindRegistryReload(reloadConfig);
            equal(machine.preservesSavedVanilla(admitted),reload!=Reload.CUSTOM);
            var equalLooking=new Result(admitted.profile(),admitted.clientInformation(),admitted.clientBrand(),admitted.acceptedAllKnownPacks());
            require(equalLooking.equals(admitted)&&!machine.preservesSavedVanilla(equalLooking),"same details are not this active admission object");
            return new PlayRegistryResume(machine,profile.entity(),this::state);
        }
        private PlayRegistryResume.State state(Result retained,calcite.game.AuthoritativeMovement.Snapshot self){
            changedOptions.set(retained);
            var boot=host.boot;var tail=host.tail;
            var wanted=ChunkPos.containing(self.position().x(),self.position().z());
            var level=new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),tail.time(),tail.spawn(),tail.weather(),
                    tail.ticking(),tail.steps(),new PlayWorldPackets.ChunkCenter(wanted.x(),wanted.z()),tail.postEffects(),tail.inventory());
            var prefix=boot.prefix();
            if(reload==Reload.WRONG_REALM){
                var a=prefix.login();var p=a.spawn();
                var moved=new PlayJoinPackets.SpawnInfo(0,"minecraft:overworld",p.mode(),p.previousMode(),p.flat(),
                        p.lastDeath(),p.portalCooldown(),p.seaLevel());
                prefix=new PlayJoinPackets.Prefix(new PlayJoinPackets.Login(a.entityId(),a.hardcore(),a.dimensions(),a.maxPlayers(),
                        a.chunkRadius(),a.simulationDistance(),a.reducedDebug(),a.showDeathScreen(),a.limitedCrafting(),
                        moved,a.onlineMode(),a.enforcesSecureChat()),prefix.difficulty(),prefix.abilities(),prefix.heldSlot());
            }
            return new PlayRegistryResume.State(prefix,boot.recipes(),boot.permissions(),boot.commands(),boot.bookSettings(),boot.book(),
                    level,new PlayRegistryResume.View(c->{throw new AssertionError("resume tried an unproved replacement chunk reader");},
                    PlayerChunkView.Rate.vanilla(),2,1,1,PlayerChunkView.DEFAULT_BYTES_PER_TICK));
        }
        Client start(Socket socket,ServerSocket listener,byte[] initial,byte[] preloadedInput,PlayJoinPackets.GameMode expectedMode)throws Exception{
            socket.connect(listener.getLocalSocketAddress(),6000);socket.setSoTimeout(12000);
            var client=new Client(socket);
            client.configure(profile.verified(),listener.getLocalPort(),CLAIMED,nonce);
            require(Arrays.equals(client.read(),ConfigurationPackets.finish()),"before-ACK admission gate");
            equal(host.allocated.get(),0);client.send(ConfigurationPackets.acceptedFinish());
            if(preloadedInput!=null)client.send(preloadedInput);
            byte[] borderBody=host.usesPreparedMotion()?nativeBorder().getFirst():null;
            var join=borderBody!=null?readJoin(client,profile.verified(),profile.entity(),profile.origin(),expectedMode,
                    PlayLevelInfoPackets.readBorder(borderBody),borderBody):
                    readJoin(client,profile.verified(),profile.entity(),profile.origin(),expectedMode);
            originalWarp.set(join);
            PlayWorldPackets.readBatchStart(client.read());
            require(Arrays.equals(client.read(),initial),"different shared source chunk");
            equal(PlayWorldPackets.readBatchFinish(client.read()),1);
            ack(client,join);
            if(preloadedInput==null)client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            return client;
        }
    }

    public static void main(String[] args)throws Exception{
        String file=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(file==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(file));
        var root=Files.createTempDirectory("calcite-shared-saved-distance-");
        try{
            var positive=Files.createDirectory(root.resolve("positive"));
            SavedWorldStartTest.setUp(positive);addTerrain(positive);seedSecond(positive);
            var before=bytesByRelativePath(positive);
            run(positive,registry,Reload.OFF);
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

    static void withRegistryResume(PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("calcite-saved-distance-registry-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);seedSecond(root);
            var before=bytesByRelativePath(root);
            run(root,registry,Reload.PINNED);
            run(root,registry,Reload.WRONG_REALM);
            checkSavedBytes(root,before);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    static void watchdogFixtures(PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("calcite-saved-watchdog-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);seedSecond(root);
            var before=bytesByRelativePath(root);
            run(root,registry,Reload.OFF,new Watchdog(false));
            run(root,registry,Reload.OFF,new Watchdog(true));
            checkSavedBytes(root,before);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    static void onFootFixtures(PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("calcite-on-foot-pose-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);
            selectSurvival(root);seedSecond(root);buildCeiling(root);
            var before=bytesByRelativePath(root);
            run(root,registry,Reload.OFF,null,true);
            checkSavedBytes(root,before);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    private static void selectSurvival(Path root)throws IOException {
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var loaded=saves.load(A.verified().id()).orElseThrow();
        var data=new LinkedHashMap<>(loaded.data().children());
        data.put("playerGameType",new NbtCodec.IntTag(0));
        saves.save(A.verified().id(),new NbtCodec.CompoundTag(data));
    }

    static void canonicalBorderFixtures(PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("calcite-saved-border-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);selectSurvival(root);seedSecond(root);
            var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/data/minecraft"));
            Path file=folder.resolve("world_border.dat");
            var settings=new LinkedHashMap<String,NbtCodec.Tag>();
            settings.put("center_x",new NbtCodec.DoubleTag(LOCAL_BORDER.x()));
            settings.put("center_z",new NbtCodec.DoubleTag(LOCAL_BORDER.z()));
            settings.put("size",new NbtCodec.DoubleTag(LOCAL_BORDER.oldSize()));
            settings.put("warning_time",new NbtCodec.IntTag(LOCAL_BORDER.warningTime()));
            settings.put("warning_blocks",new NbtCodec.IntTag(LOCAL_BORDER.warningBlocks()));
            settings.put("damage_per_block",new NbtCodec.DoubleTag(.2));
            settings.put("safe_zone",new NbtCodec.DoubleTag(5));
            settings.put("lerp_time",new NbtCodec.LongTag(1));
            settings.put("lerp_target",new NbtCodec.DoubleTag(19));
            writeBorderFixture(file,settings);
            byte[] movingFile=Files.readAllBytes(file);
            try(var moving=SavedWorldStart.open(root)){
                var border=moving.liveBorder("fixture:deep");
                equal(border.packet(),new PlayLevelInfoPackets.Border(LOCAL_BORDER.x(),LOCAL_BORDER.z(),
                        LOCAL_BORDER.oldSize(),19,1,LOCAL_BORDER.absoluteMaxSize(),LOCAL_BORDER.warningBlocks(),LOCAL_BORDER.warningTime()));
                var other=moving.border("minecraft:overworld");
                border.tick();
                equal(border.packet(),new PlayLevelInfoPackets.Border(LOCAL_BORDER.x(),LOCAL_BORDER.z(),
                        19,19,0,LOCAL_BORDER.absoluteMaxSize(),LOCAL_BORDER.warningBlocks(),LOCAL_BORDER.warningTime()));
                equal(moving.border("minecraft:overworld"),other);
            }
            require(Arrays.equals(Files.readAllBytes(file),movingFile),"read-only moving border fixture wrote its file");
            settings.put("lerp_time",new NbtCodec.LongTag(0));writeBorderFixture(file,settings);
            var before=bytesByRelativePath(root);
            try(var checked=SavedWorldStart.open(root)){
                equal(checked.border("fixture:deep"),LOCAL_BORDER);
                equal(checked.border(),new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,300));
                try{checked.prepareLanding(fixtureAuth(A),"fixture:deep",new BlockPos(0,64,-1));
                    throw new AssertionError("logical outside coordinate was accepted for saved preparation");}
                catch(IOException refused){require(refused.getMessage().contains("outside the saved realm"),"unrelated logical border denial");}
            }
            run(root,registry,Reload.OFF,null,false,true);
            checkSavedBytes(root,before);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void writeBorderFixture(Path file,Map<String,NbtCodec.Tag> settings)throws IOException{
        byte[] bytes=NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(Map.of(
                "DataVersion",new NbtCodec.IntTag(MinecraftProtocol.DATA_VERSION),"data",new NbtCodec.CompoundTag(settings)))));
        try(var gzip=new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))){gzip.write(bytes);}
    }

    private static void buildCeiling(Path root)throws IOException{
        var path=root.resolve("dimensions/fixture/deep/region");
        var names=VanillaWorldRegistries.v26_4_1();
        var states=names.blockStates();
        var slab=BlockStateSyntax.parse(names,"minecraft:stone_slab[type=top,waterlogged=false]",false).state();
        try(var file=AnvilRegionFile.open(path,CENTER.regionX(),CENTER.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();
            var lower=doc.section(3).orElseThrow();var upper=doc.section(4).orElseThrow();
            var floor=lower.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            var ceiling=upper.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            floor.set(15,15,14,1);ceiling.set(15,1,14,slab);
            doc.withSection(lower.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor))
                    .withSection(upper.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,ceiling)).writeTo(file,AnvilCompression.DEFLATE,412);
        }
    }
    static void crossQuitFixtures(PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("calcite-saved-cross-chunk-quit-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);seedSecond(root);
            var before=bytesByRelativePath(root);
            run(root,registry,Reload.OFF,null,false,false,true);
            checkSavedBytes(root,before);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private record NativeQuit(int sourceSim,int adjacentSim,int sourceLoad,int adjacentLoad,int holders,
                              int dropping,int sourceTickets,int adjacentTickets) {
        static Map<String,NativeQuit> read()throws IOException{
            var trace=new LinkedHashMap<String,NativeQuit>();
            try(var in=Objects.requireNonNull(SharedSavedWorldDistanceTest.class.getResourceAsStream("/saved-cross-chunk-quit-distance.txt"))){
                for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                    var words=line.split(" ");
                    equal(words.length,9);
                    int[] n=new int[8];for(int i=0;i<n.length;i++)n[i]=Integer.parseInt(words[i+1]);
                    require(trace.put(words[0],new NativeQuit(n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7]))==null,"duplicate native phase");
                }
            }
            equal(trace.keySet(),Set.of("one","two","cross","quit","reaped","last"));
            var old=trace.get("quit");var reaped=trace.get("reaped");
            require(old.dropping()>0&&old.holders()-reaped.holders()==old.dropping()&&reaped.dropping()==0,
                    "native did not reap precisely the retired holders");
            equal(old.sourceSim(),reaped.sourceSim());equal(old.adjacentSim(),reaped.adjacentSim());
            equal(old.sourceTickets(),1);equal(old.adjacentTickets(),0);
            return Map.copyOf(trace);
        }
        void compare(Trace actual){
            equal(actual.source().simulation(),sourceSim);equal(actual.next().simulation(),adjacentSim);
            equal(actual.source().loading(),sourceLoad);equal(actual.next().loading(),adjacentLoad);
            equal(actual.holders(),holders);
        }
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Reload reload)throws Exception{
        run(root,registry,reload,null);
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Reload reload,Watchdog watchdog)throws Exception{
        run(root,registry,reload,watchdog,false);
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Reload reload,Watchdog watchdog,boolean pose)throws Exception{
        run(root,registry,reload,watchdog,pose,false);
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Reload reload,Watchdog watchdog,boolean pose,boolean border)throws Exception{
        run(root,registry,reload,watchdog,pose,border,false);
    }
    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Reload reload,Watchdog watchdog,boolean pose,
                            boolean border,boolean crossQuit)throws Exception{
        Map<String,NativeQuit> reference=crossQuit?NativeQuit.read():Map.of();
        byte[] source=feed(root).read(CENTER).orElseThrow().encode(), frontier=feed(root).read(PROBE).orElseThrow().encode();
        var worldOwner=new WorldOwner();var stopping=new AtomicBoolean();
        try(var saved=SavedWorldStart.open(root);var listener=new ServerSocket();var aSocket=new Socket();var bSocket=new Socket();
            var network=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();var tick=Executors.newSingleThreadExecutor()){
            var a=new Peer(saved,registry,worldOwner,A,reload);var b=new Peer(saved,registry,worldOwner,B,reload==Reload.OFF?Reload.OFF:Reload.CUSTOM);var peers=List.of(a,b);
            if(pose)a.host.enableFixtureOnFootInput();
            if(border){a.host.enableFixturePreparedMotion();b.host.enableFixturePreparedMotion();}
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(10000);
            var coordinator=tick.submit(()->{
                try{
                    while(!stopping.get()){
                        if(watchdog!=null&&watchdog.paused()){Thread.sleep(2);continue;}
                        long now=watchdog==null?System.nanoTime()/1_000_000:watchdog.now.get();
                        for(var p:peers){
                            p.bridge.tick();
                            if(p.reloadRequested.compareAndSet(true,false))p.reloadAccepted.set(p.play.requestRegistryReload());
                            p.play.tick(now);
                        }
                        worldOwner.settle();
                        if(watchdog!=null)watchdog.visited.set(now);
                        Thread.sleep(pose?14:2);
                    }
                }finally{
                    for(var p:peers){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}
                    worldOwner.settle();
                }
                return null;
            });
            try{
                var watchingA=network.submit(()->a.accept(listener,storage,root));
                var expectedMode=pose||border?PlayJoinPackets.GameMode.SURVIVAL:PlayJoinPackets.GameMode.CREATIVE;
                List<byte[]> nativePose=pose?nativePoseFrames():List.of();
                var clientA=a.start(aSocket,listener,source,pose?nativePose.getFirst():null,expectedMode);
                if(pose)beforeOnFoot(a,clientA,nativePose);
                until(()->worldOwner.snapshot.get()!=null&&worldOwner.snapshot.get().players()==1);
                var alone=worldOwner.snapshot.get();
                if(crossQuit)reference.get("one").compare(alone);
                equal(alone.source().simulation(),29);equal(alone.source().holder().orElseThrow().readiness(),EntityReadiness.READY);
                var watchingB=network.submit(()->b.accept(listener,storage,root));
                var clientB=b.start(bSocket,listener,source,null,expectedMode);
                until(()->worldOwner.snapshot.get()!=null&&worldOwner.snapshot.get().players()==2);
                var shared=worldOwner.snapshot.get();
                if(crossQuit)reference.get("two").compare(shared);
                equal(shared.source(),alone.source());equal(shared.next(),alone.next());equal(shared.frontier(),alone.frontier());
                equal(shared.holders(),alone.holders());equal(worldOwner.duplicateDenied.get(),1);
                if(pose){
                    onFoot(a,clientA,nativePose);
                    require(b.play.connected()&&b.host.inputSeen.get()==null,"A's pose input leaked into B's owner");
                    equal(b.host.latest.get().profile().body().pose(),PlayerPose.STANDING);equal(worldOwner.snapshot.get(),shared);
                }

                if(crossQuit){
                    until(()->a.host.latest.get()!=null&&a.host.latest.get().loaded()&&!a.host.latest.get().awaitingTeleport()&&
                            b.host.latest.get()!=null&&b.host.latest.get().loaded()&&!b.host.latest.get().awaitingTeleport());
                    var moved=new Vec3(.25,64,-.5);move(clientA,moved,54,8);
                    until(()->a.host.latest.get().position().equals(moved));
                    until(()->worldOwner.snapshot.get().next().simulation()==29);
                    reference.get("cross").compare(worldOwner.snapshot.get());
                    equal(b.host.latest.get().position(),B.origin());
                    equal(PlayWorldPackets.readChunkCenter(clientA.read()),new PlayWorldPackets.ChunkCenter(0,-1));
                    for(int z=-4;z<=2;z++){
                        var r=new PacketReader(clientA.read());equal(r.varInt(),PacketRegistry.id(PLAY,CLIENTBOUND,"forget_level_chunk"));
                        equal(ChunkPos.unpack(r.i64()),new ChunkPos(-4,z));r.finish();
                    }
                }
                if(border)moveAtBorder(a,b,clientA,shared,worldOwner);
                if(reload!=Reload.OFF)reconfigure(a,b,clientA,clientB,aSocket,worldOwner,source,shared);
                if(watchdog!=null){
                    watchdog(watchdog,a,b,aSocket,bSocket,clientA,clientB,shared,worldOwner);
                    try{watchingA.get(8,TimeUnit.SECONDS);throw new AssertionError("failed keep-alive returned as clean EOF");}
                    catch(ExecutionException expected){require(expected.getCause() instanceof calcite.wire.ProtocolException p&&
                            ConnectionKeepAlive.TIMEOUT_TRANSLATION.equals(p.getMessage()),"unrelated watchdog failure "+expected.getCause());}
                }else if(reload==Reload.WRONG_REALM){
                    try{watchingA.get(8,TimeUnit.SECONDS);throw new AssertionError("wrong realm resumed");}
                    catch(ExecutionException expected){require(expected.getCause() instanceof calcite.wire.ProtocolException p&&
                            p.getMessage().contains("admitted saved realm"),"wrong reentry denial "+expected.getCause());}
                }else{
                    aSocket.shutdownOutput();
                    equal(watchingA.get(8,TimeUnit.SECONDS).auth().profile(),A.verified());
                }
                until(()->worldOwner.snapshot.get().players()==1);
                if(crossQuit)reference.get("reaped").compare(worldOwner.snapshot.get());
                equal(worldOwner.snapshot.get(),alone); // includes original holder serial, simulation and total holders
                require(b.play.connected()&&b.host.closed.get()==null,"A released B's connection");

                if(border){
                    move(clientB,RETAINED_PEER_MOVE,31,7);
                    until(()->b.host.latest.get().position().equals(RETAINED_PEER_MOVE));
                    equal(worldOwner.snapshot.get(),alone);
                }else{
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
                }

                bSocket.shutdownOutput();
                equal(watchingB.get(8,TimeUnit.SECONDS).auth().profile(),B.verified());
                until(()->worldOwner.snapshot.get().players()==0&&worldOwner.snapshot.get().holders()==0);
                if(crossQuit)reference.get("last").compare(worldOwner.snapshot.get());
                equal(worldOwner.snapshot.get().source().loading(),45);equal(worldOwner.snapshot.get().source().simulation(),33);
                equal(a.host.closed.get().reason(),watchdog!=null?BoundedPlayTranscript.CloseReason.KEEP_ALIVE_FAILED:
                        reload==Reload.WRONG_REALM?BoundedPlayTranscript.CloseReason.REJECTED_PACKET:BoundedPlayTranscript.CloseReason.PEER_EOF);
                if(watchdog!=null){
                    equal(a.host.closed.get().snapshot().position(),A.origin());
                    equal(a.host.closed.get().failure().orElseThrow().getMessage(),ConnectionKeepAlive.TIMEOUT_TRANSLATION);
                }
                equal(b.host.closed.get().snapshot().position(),border?RETAINED_PEER_MOVE:B_MOVED);
                for(var peer:peers){
                    equal(peer.authenticates.get(),1);equal(peer.host.opens.get(),1);equal(peer.host.allocated.get(),1);
                    require(!peer.play.connected(),"socket lease retained after close");
                }
            }finally{if(watchdog!=null)watchdog.release();stopping.set(true);coordinator.get(8,TimeUnit.SECONDS);}
        }
    }

    private static List<byte[]> nativeBorder()throws IOException {
        try(var in=Objects.requireNonNull(SharedSavedWorldDistanceTest.class.getResourceAsStream("/saved-realm-border-779.hex"))){
            return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII)
                    .lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    private static void moveAtBorder(Peer a,Peer b,Client client,Trace shared,WorldOwner owner)throws Exception{
        var frames=nativeBorder();equal(frames.size(),4);
        until(()->a.host.latest.get()!=null&&a.host.latest.get().loaded()&&!a.host.latest.get().awaitingTeleport()&&
                b.host.latest.get()!=null&&b.host.latest.get().loaded()&&!b.host.latest.get().awaitingTeleport());
        equal(PlayLevelInfoPackets.readBorder(frames.getFirst()),LOCAL_BORDER);
        client.send(frames.get(1));client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
        until(()->a.host.latest.get().position().equals(EDGE_CLEAR));
        require(EDGE_CLEAR.x()>LOCAL_BORDER.x()+LOCAL_BORDER.oldSize()/2&&!a.host.latest.get().awaitingTeleport(),
                "grid-rounded border incorrectly clamped the logical edge");
        client.send(frames.get(2));client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
        var correction=client.read();require(Arrays.equals(correction,frames.get(3)),"saved border native correction body differs");
        var warp=PlayJoinBootstrap.readPosition(correction);
        equal(new Vec3(warp.x(),warp.y(),warp.z()),EDGE_CLEAR);
        equal(a.host.movement.get().outcome(),calcite.game.AuthoritativeMovement.Outcome.BLOCKED);
        require(a.host.movement.get().movedWrongly()&&THROUGH_BORDER.x()>0,"move did not encounter native border clip");
        ack(client,warp);
        until(()->!a.host.latest.get().awaitingTeleport());
        equal(a.host.latest.get().position(),EDGE_CLEAR);
        equal(b.host.latest.get().position(),B.origin());require(b.play.connected(),"border rejection affected second peer");
        equal(owner.snapshot.get().source().holder().orElseThrow().serial(),shared.source().holder().orElseThrow().serial());
    }

    private static List<byte[]> nativePoseFrames()throws IOException{
        List<byte[]> nativeFrames;
        try(var in=Objects.requireNonNull(SharedSavedWorldDistanceTest.class.getResourceAsStream("/saved-on-foot-pose-779.hex"))){
            nativeFrames=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII)
                    .lines().map(HexFormat.of()::parseHex).toList();
        }
        equal(nativeFrames.size(),6);
        return nativeFrames;
    }
    private static void beforeOnFoot(Peer a,Client client,List<byte[]> nativeFrames)throws Exception {
        until(()->a.host.latest.get()!=null&&!a.host.latest.get().awaitingTeleport());
        byte[] shift=nativeFrames.get(0),loaded=nativeFrames.get(2);
        equal(PlayHeldInputPackets.read(shift),new PlayHeldInputPackets.Input(160));
        until(()->a.host.beforeFirstInputTick.get()!=null);
        var before=a.host.beforeFirstInputTick.get();
        require(!before.loaded(),"recorded first input ran after initial load gate");
        equal(before.profile().body().pose(),PlayerPose.STANDING);
        equal(a.host.inputSeen.get(),new PlayMotionBinding.OnFootInput(160,false));
        client.send(loaded);
        until(()->a.host.latest.get().loaded());
        equal(a.host.inputSeen.get(),new PlayMotionBinding.OnFootInput(160,false));
        equal(a.host.latest.get().profile().body().pose(),PlayerPose.STANDING);
    }
    private static void onFoot(Peer a,Client client,List<byte[]> nativeFrames)throws Exception {
        byte[] shift=nativeFrames.get(0),release=nativeFrames.get(1),tick=nativeFrames.get(3);
        equal(PlayHeldInputPackets.read(release),new PlayHeldInputPackets.Input(0));
        equal(a.host.inputSeen.get(),new PlayMotionBinding.OnFootInput(160,false));
        equal(a.host.latest.get().profile().body().pose(),PlayerPose.STANDING);
        client.send(shift);
        until(()->a.host.latest.get().profile().body().pose()==PlayerPose.CROUCHING);
        equal(a.host.inputSeen.get(),new PlayMotionBinding.OnFootInput(160,true));
        client.send(nativeFrames.get(4));client.send(tick);
        until(()->a.host.latest.get().position().equals(UNDER_CEILING));
        var before=a.host.latest.get().tick();
        client.send(release);client.send(tick);
        until(()->a.host.inputSeen.get().equals(new PlayMotionBinding.OnFootInput(0,false))&&a.host.latest.get().tick()>before+2);
        equal(a.host.latest.get().position(),UNDER_CEILING);
        equal(a.host.latest.get().profile().body().pose(),PlayerPose.CROUCHING);
        client.send(nativeFrames.get(5));client.send(tick);
        until(()->a.host.latest.get().position().equals(A.origin())&&a.host.latest.get().profile().body().pose()==PlayerPose.STANDING);
    }

    private static void watchdog(Watchdog clock,Peer a,Peer b,Socket socketA,Socket socketB,
                                 Client clientA,Client clientB,Trace both,WorldOwner world)throws Exception{
        List<byte[]> nativeFrames;
        try(var in=Objects.requireNonNull(SharedSavedWorldDistanceTest.class.getResourceAsStream("/saved-play-liveness-779.hex"))){
            nativeFrames=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII)
                    .lines().map(HexFormat.of()::parseHex).toList();
        }
        equal(nativeFrames.size(),4);
        until(()->a.host.latest.get()!=null&&a.host.latest.get().loaded()&&!a.host.latest.get().awaitingTeleport()&&
                b.host.latest.get()!=null&&b.host.latest.get().loaded()&&!b.host.latest.get().awaitingTeleport());
        clock.advance(Watchdog.FIRST-1);
        quiet(socketA,clientA,"early challenge for A");
        quiet(socketB,clientB,"early challenge for B");
        clock.advance(Watchdog.FIRST);
        challenge(clientA,nativeFrames.get(0),Watchdog.FIRST);
        challenge(clientB,nativeFrames.get(0),Watchdog.FIRST);

        clock.advance(Watchdog.FIRST+125);
        clientB.send(nativeFrames.get(3));
        clientB.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(11,3,1)));
        clientB.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
        until(()->b.host.latest.get().facing().yaw()==11);
        equal(world.snapshot.get(),both);

        if(clock.wrongEcho){
            clientA.send(ConnectionPackets.keepAlive(PLAY,SERVERBOUND,Watchdog.FIRST-1));
            timeoutFrame(clientA,nativeFrames.get(2));
            equal(clientA.next(),null);
            clock.advance(Watchdog.SECOND);
            challenge(clientB,nativeFrames.get(1),Watchdog.SECOND);
        }else{
            clock.advance(Watchdog.SECOND-1);
            quiet(socketA,clientA,"A closed before exact outstanding deadline");
            quiet(socketB,clientB,"B sent second challenge before exact interval");
            clock.pauseAt.set(Watchdog.SECOND);
            clock.advance(Watchdog.SECOND); // exactly one owner pass, pre-quit but no more active input
            timeoutFrame(clientA,nativeFrames.get(2));
            challenge(clientB,nativeFrames.get(1),Watchdog.SECOND);
            equal(world.snapshot.get(),both);
            require(a.play.connected()&&a.host.closed.get()==null,"owner retired A before the next pass");
            quiet(socketA,clientA,"unexpected output/EOF before next owner cleanup pass");
            clock.release();
            equal(clientA.next(),null);
        }
        clientB.send(ConnectionPackets.keepAlive(PLAY,SERVERBOUND,Watchdog.SECOND));
        require(b.play.connected()&&b.host.closed.get()==null,"watchdog contaminated independent session");
    }

    private static void quiet(Socket socket,Client client,String error)throws IOException{
        socket.setSoTimeout(100);
        try{client.next();throw new AssertionError(error);}
        catch(SocketTimeoutException expected){/* no packet and no EOF */}
        finally{socket.setSoTimeout(10000);}
    }
    private static void challenge(Client client,byte[] reference,long timestamp)throws IOException{
        var packet=client.read();
        require(Arrays.equals(packet,reference),"native keep-alive body differs");
        equal(ConnectionPackets.readKeepAlive(PLAY,CLIENTBOUND,packet),timestamp);
    }
    private static void timeoutFrame(Client client,byte[] reference)throws IOException{
        var packet=client.read();
        require(Arrays.equals(packet,reference),"native terminal timeout body differs");
        equal(ConnectionPackets.readDisconnect(PLAY,packet),
                new NbtCodec.CompoundTag(Map.of("translate",new NbtCodec.StringTag(ConnectionKeepAlive.TIMEOUT_TRANSLATION))));
    }

    private static final List<String> RESUME_ORDER=List.of(
            "login","change_difficulty","player_abilities","set_held_slot","update_recipes","entity_event","commands",
            "recipe_book_settings","recipe_book_add","player_info_update","player_position","initialize_border","set_time",
            "set_default_spawn_position","game_event","ticking_state","ticking_step","set_chunk_cache_center","post_effects","container_set_content");

    private static void reconfigure(Peer a,Peer b,Client clientA,Client clientB,Socket socketA,WorldOwner coordinator,
                                    byte[] source,Trace shared)throws Exception{
        until(()->a.host.latest.get()!=null&&a.host.latest.get().loaded()&&!a.host.latest.get().awaitingTeleport()&&
                b.host.latest.get()!=null&&b.host.latest.get().loaded()&&!b.host.latest.get().awaitingTeleport());
        a.reloadRequested.set(true);
        until(()->a.reloadAccepted.get()!=null);equal(a.reloadAccepted.get(),true);
        RegistryReconfiguration.readStart(clientA.read());
        equal(coordinator.snapshot.get(),shared);

        b.reloadRequested.set(true);
        until(()->b.reloadAccepted.get()!=null);equal(b.reloadAccepted.get(),false);
        clientB.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(11,3,1)));
        clientB.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
        until(()->b.host.latest.get().facing().yaw()==11);
        // Same open source membership during the old-listener packet drain; this old move would cross x==0.
        move(clientA,new Vec3(.5,64,-.5),92,7);
        equal(coordinator.snapshot.get(),shared);
        clientA.send(RegistryReconfiguration.ackPacket());
        var known=ConfigurationPackets.readKnownPacks(CLIENTBOUND,clientA.read());
        equal(known,List.of(new ConfigurationPackets.KnownPack("minecraft","core","26.4.1")));
        var options=new ConfigurationPackets.ClientInformation("pt_br",(byte)7,ConfigurationPackets.ChatVisibility.FULL,true,127,
                ConfigurationPackets.MainHand.RIGHT,false,true,ConfigurationPackets.ParticleStatus.ALL);
        clientA.send(ConfigurationPackets.writeClientInformation(options));
        clientA.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of()));
        int entries=0;
        for(var expected:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER){
            var packet=ConfigurationPackets.readRegistry(clientA.read());equal(packet.id(),expected);
            require(packet.entries().stream().allMatch(entry->entry.data()!=null),"expected full official registry");
            entries+=packet.entries().size();
        }
        equal(entries,601);
        require(!ConfigurationPackets.readTags(clientA.read()).isEmpty(),"missing official tags");
        require(Arrays.equals(clientA.read(),ConfigurationPackets.finish()),"duplicate initial spawn task on registry reentry");
        equal(coordinator.snapshot.get(),shared);equal(a.host.latest.get().position(),A.origin());
        clientA.send(ConfigurationPackets.acceptedFinish());
        if(a.reload==Reload.WRONG_REALM){
            equal(clientA.next(),null); // bad-world owner plan emitted no new Play bootstrap or chunk body
            return;
        }

        PlayJoinBootstrap.PlayerPosition reteleport=null;
        for(String expected:RESUME_ORDER){
            var body=clientA.read();
            equal(PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt()),expected);
            switch(expected){
                case "login" -> {var login=PlayJoinPackets.readLogin(body);
                    equal(login.entityId(),A.entity());equal(login.spawn().dimension(),"fixture:deep");equal(login.spawn().dimensionType(),3);}
                case "player_position" -> {reteleport=PlayJoinBootstrap.readPosition(body);
                    equal(reteleport.teleportId(),a.originalWarp.get().teleportId()+1);
                    equal(new Vec3(reteleport.x(),reteleport.y(),reteleport.z()),A.origin());equal(reteleport.yaw(),-45F);}
                case "set_chunk_cache_center" -> equal(PlayWorldPackets.readChunkCenter(body),new PlayWorldPackets.ChunkCenter(-1,-1));
                default -> {}
            }
        }
        equal(a.changedOptions.get().profile(),A.verified());equal(a.changedOptions.get().clientInformation(),options);
        equal(coordinator.snapshot.get(),shared);
        PlayWorldPackets.readBatchStart(clientA.read());
        require(Arrays.equals(clientA.read(),source),"resumed listener did not reuse its checked saved Anvil projection");
        equal(PlayWorldPackets.readBatchFinish(clientA.read()),1);
        ack(clientA,Objects.requireNonNull(reteleport));
        clientA.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(19,4,1)));
        clientA.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
        until(()->a.host.latest.get().facing().yaw()==19);
        equal(b.host.latest.get().facing().yaw(),11F);
        equal(coordinator.snapshot.get(),shared);
    }

}
