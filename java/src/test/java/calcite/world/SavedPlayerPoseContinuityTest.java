package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class SavedPlayerPoseContinuityTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(501,1),"LoadedPlayer",List.of()),
            B=new LoginPackets.Profile(new UUID(501,177),"SecondPlayer",List.of());
    private static final UUID UNVERIFIED=new UUID(501,343);
    private static final String DIMENSION="fixture:deep";
    private static final Vec3 ORIGIN_B=new Vec3(-.5,64,-2.5), A_SAVED=new Vec3(-.3,64,-.55), B_MOVED=new Vec3(.25,64,-2.5);
    private static final ChunkPos FRONTIER=new ChunkPos(2,-1);
    private record Trace(int members,long serial) {}

    private static final class Owner {
        SavedDistanceOwner graph;
        final AtomicReference<Trace> trace=new AtomicReference<>();
        DistanceRoute enter(SavedWorldStart.Prepared prepared,PlayerPlacement.Join joined)throws IOException{
            if(graph==null){
                graph=new SavedDistanceOwner(prepared,joined,2,2,true);
                return new DistanceRoute(graph,graph.member());
            }
            return new DistanceRoute(graph,graph.member(prepared,joined));
        }
        void settle(){
            if(graph==null)return;
            graph.settleBetweenTicks();
            if(graph.members()==0)graph.reclaimUnloaded();
            var holder=graph.levels(CENTER).holder();
            trace.set(new Trace(graph.members(),holder.map(h->h.serial()).orElse(-1L)));
        }
    }

    private static final class Peer {
        final LoginPackets.Profile profile;
        final UUID nonce;
        final SavedWorldStart world;
        final int entity;
        final Headless headless;
        final ConfigSpawnBridge bridge;
        final BoundedPlayTranscript play;
        final LoginConfigurationSession wire;
        final LoginConfigurationSession.Configuration configuration;
        final AtomicReference<SavedWorldStart.PlayerSession> reservation=new AtomicReference<>();
        final AtomicReference<IOException> occupied=new AtomicReference<>();
        final AtomicInteger verified=new AtomicInteger();
        final AtomicBoolean askRegistryChange=new AtomicBoolean();
        final AtomicReference<Boolean> registryChange=new AtomicReference<>();
        final CompletableFuture<BoundedPlayTranscript.CloseInfo> drained=new CompletableFuture<>();
        final boolean fenced;
        final byte[] stockJoin;
        StockInventoryTcpTest.StockOwner stock;
        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Owner owner,
             LoginPackets.Profile profile,int entity,Vec3 origin,boolean fenced,byte[] stockJoin)throws IOException{
            this.world=world;this.profile=profile;this.entity=entity;this.fenced=fenced;this.stockJoin=stockJoin;
            nonce=new UUID(776,entity);
            headless=new Headless(world,registry,profile,null,owner::enter,entity,origin);
            headless.enableFixturePreparedMotion();
            bridge=new ConfigSpawnBridge(new ConfigSpawnBridge.Host(){
                public PlayerPlacement begin(Result auth)throws IOException{return headless.begin(auth);}
                public void recheckAdmission(Result auth){headless.recheckAdmission(auth);}
                public int nextEntityId(){return headless.nextEntityId();}
                public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
                    var base=headless.bootstrap(auth,joined);
                    if(stockJoin!=null){
                        equal(joined.mode(),PlayJoinPackets.GameMode.SURVIVAL);
                        stock=new StockInventoryTcpTest.StockOwner(StockPlayerSlots.restore(joined.savedData()),
                                headless::inventoryReady,false,null);
                        var tail=headless.tail;
                        var envelope=new PlayLevelInfoPackets.Content(0,stock.initial.state(),tail.inventory().slots(),tail.inventory().carried());
                        headless.tail=new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),tail.time(),tail.spawn(),tail.weather(),
                                tail.ticking(),tail.steps(),tail.view(),tail.postEffects(),envelope);
                    }
                    return base;
                }
            },1,Duration.ofSeconds(10));
            play=new BoundedPlayTranscript(new BoundedPlayTranscript.Host(){
                public BoundedPlayTranscript.Session open(Result actual)throws IOException{
                    return headless.open(actual,stock==null?null:stock.route(),null,null,true);
                }
                public void closed(Result actual,BoundedPlayTranscript.CloseInfo close)throws IOException{
                    headless.closed(actual,close);
                    try{
                        var lease=reservation.get();
                        if(stock==null)lease.drained(actual,close);
                        else lease.drainedStock(actual,close,stock.items,stock.carried());
                        refused(lease::flush,"storage lane");
                        drained.complete(close);
                    }catch(IOException|RuntimeException error){drained.completeExceptionally(error);throw error;}
                }
            },24,4,Duration.ofSeconds(5));
            configuration=world.configuration(registry,"verified-pose-continuity-fixture");
            wire=new LoginConfigurationSession((name,digest,ip)->{
                require(name.equals(profile.name())&&digest.matches("[0-9A-V]{40}")&&ip.isLoopbackAddress(),"fixture authority");
                verified.incrementAndGet();return Optional.of(profile);
            },configuration,nonce,32,true);
        }
        void accept(ServerSocket listener,ExecutorService storage)throws IOException{
            try(var socket=listener.accept()){
                socket.setSoTimeout(12000);var in=socket.getInputStream();
                equal(MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in)).intent(),MinecraftProtocol.Intent.LOGIN);
                try{
                    wire.runWithPlayConversation(in,socket.getOutputStream(),socket.getInetAddress(),r->{
                        var lease=world.reservePlayer(r);
                        reservation.set(lease);
                        var complete=false;
                        try{
                            var ready=getStorage(storage.submit(lease::prepare));
                            headless.ready.set(new Ready(ready,null));
                            var admitted=bridge.prepare(r);
                            complete=true;
                            return new LoginConfigurationSession.PreparedSpawn(){
                                public PlayJoinBootstrap.Bootstrap admit(Result finalOptions)throws IOException{return admitted.admit(finalOptions);}
                                public Optional<PlayPreChunkJoin> preChunkTail(Result finalOptions){return Optional.of(headless.tail);}
                                public Optional<PlayContainerPackets.ContentUpdate<Stack>> preChunkStockInventory(Result finalOptions){
                                    equal(finalOptions.profile(),profile);
                                    return stock==null?Optional.empty():Optional.of(stock.initial);
                                }
                                public void close()throws IOException{try{admitted.close();}finally{lease.close();}}
                            };
                        }finally{if(!complete)lease.close();}
                    },(r,channel)->play.run(r,new BoundedPlayTranscript.PacketChannel(){
                        public byte[] receive()throws IOException{return channel.receive();}
                        public void send(byte[] body)throws IOException{channel.send(body);}
                        public void stopReading()throws IOException{if(!socket.isInputShutdown())socket.shutdownInput();}
                    },stockJoin==null?null:new PlayRegistryResume(channel.bindRegistryReload(configuration),entity,(retained,pose)->{
                        throw new AssertionError("fixed saved inventory entered registry reconfiguration");
                    })));
                }catch(IOException expected){
                    if(!fenced||!expected.getMessage().contains("still in progress"))throw expected;
                    occupied.set(expected);
                }
            }
        }
        Client configure(Socket socket,ServerSocket listener)throws Exception{
            socket.connect(listener.getLocalSocketAddress(),6000);socket.setSoTimeout(12000);
            var c=new Client(socket);c.configure(profile,listener.getLocalPort(),UNVERIFIED,nonce);
            return c;
        }
        Client join(Socket socket,ServerSocket listener,byte[] expectedChunk,Vec3 where,Rotation angles)throws Exception{
            var c=configure(socket,listener);
            equal(verified.get(),1);
            require(Arrays.equals(c.read(),ConfigurationPackets.finish()),"finish before owner checked saved data");
            equal(headless.allocated.get(),0);c.send(ConfigurationPackets.acceptedFinish());
            var teleport=readAdmission(c,where,angles);
            PlayWorldPackets.readBatchStart(c.read());
            require(Arrays.equals(expectedChunk,c.read()),"real loaded initial chunk differs");
            equal(PlayWorldPackets.readBatchFinish(c.read()),1);
            c.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(teleport.teleportId(),
                    teleport.x(),teleport.y(),teleport.z(),teleport.yaw(),teleport.pitch())));
            c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            until(()->headless.latest.get()!=null&&headless.latest.get().loaded()&&!headless.latest.get().awaitingTeleport());
            return c;
        }
        private PlayJoinBootstrap.PlayerPosition readAdmission(Client client,Vec3 expected,Rotation rotation)throws Exception{
            PlayJoinBootstrap.PlayerPosition warp=null;
            for(String kind:PLAY_ORDER){
                byte[] body=client.read();
                equal(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt()),kind);
                switch(kind){
                    case "login" -> {var packet=PlayJoinPackets.readLogin(body);equal(packet.entityId(),entity);equal(packet.spawn().dimension(),DIMENSION);}
                    case "set_held_slot" -> equal(PlayJoinPackets.readHeldSlot(body),5);
                    case "container_set_content" -> {
                        if(stockJoin!=null)StockInventoryTcpTest.bytes(body,stockJoin,"pinned same-menu stock join or reconnect");
                    }
                    case "player_position" -> {
                        warp=PlayJoinBootstrap.readPosition(body);
                        equal(new Vec3(warp.x(),warp.y(),warp.z()),expected);
                        equal(new Rotation(warp.yaw(),warp.pitch()),rotation);
                    }
                    default -> {}
                }
            }
            return Objects.requireNonNull(warp);
        }
    }

    public static void main(String[] args)throws Exception{
        if (System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT") == null) {
            StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");
            return;
        }
        exercise(null);
    }

    static void exercise(Map<String,byte[]> stock)throws Exception{
        String local=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(local==null){System.out.println("Saved player continuity skipped: requires the verified local official registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(local));var root=Files.createTempDirectory("calcite-player-pose-continuity-");
        try{
            SavedWorldStartTest.setUp(root);addTerrain(root);
            var file=root.resolve("players/data");
            var store=new PlayerSaveFiles(file,Clock.systemUTC());
            var old=store.load(A.id()).orElseThrow().data();
            var fields=new LinkedHashMap<String,Tag>(old.children());
            if(stock!=null)fields.putAll(StockInventoryTcpTest.player((CompoundTag)NbtCodec.readNetwork(stock.get("saved-before")),
                    "stock and pose continuity").children());
            fields.put("fixture_marker",new StringTag("player continuity"));
            store.save(A.id(),new CompoundTag(fields));
            store.save(B.id(),PlayerSaveFiles.withPose(old,DIMENSION,position(ORIGIN_B),new Rotation(-45,12)));
            store.save(UNVERIFIED,PlayerSaveFiles.withPose(old,DIMENSION,new Position(-8,64,-8),new Rotation(81,1)));
            var bytesBefore=bytesByRelativePath(root);
            run(root,registry,stock);
            var current=store.load(A.id()).orElseThrow().data();
            equal(current.children().get("UUID"),new IntArrayTag(new int[]{0,501,0,1}));
            equal(current.children().get("fixture_marker"),new StringTag("player continuity"));
            equal(current.children().get("SelectedItemSlot"),new IntTag(5));
            if(stock!=null){
                StockInventoryTcpTest.bytes(NbtCodec.writeNetwork(new CompoundTag(Map.of("Inventory",current.children().get("Inventory")))),
                        stock.get("saved-after"),"one saved pose document also contains exact original authoritative Inventory");
                var restored=StockPlayerSlots.restore(current);
                equal(restored.menuSlot(36).count(),64);equal(restored.menuSlot(37).count(),2);
                equal(restored.menuSlot(44).count(),64);equal(restored.menuSlot(10).count(),20);
                equal(SavedPlayerPosition.read(current).position(),Optional.of(position(A_SAVED)));
                equal(SavedPlayerPosition.read(current).rotation(),Optional.of(new Rotation(35,7)));
                equal(current.children().get("FixtureOwner"),new StringTag("stock and pose continuity"));
            }
            var prior=file.resolve(A.id()+".dat_old");
            require(Arrays.equals(bytesBefore.get(root.relativize(file.resolve(A.id()+".dat"))),Files.readAllBytes(prior)),"wrong .dat_old generation");
            bytesBefore.remove(root.relativize(prior));bytesBefore.remove(root.relativize(file.resolve(A.id()+".dat")));
            var unchanged=bytesByRelativePath(root);
            unchanged.remove(root.relativize(prior));unchanged.remove(root.relativize(file.resolve(A.id()+".dat")));
            equal(bytesBefore.keySet(),unchanged.keySet());
            for(var e:bytesBefore.entrySet())require(Arrays.equals(e.getValue(),unchanged.get(e.getKey())),"unexpected same-realm write: "+e.getKey());
            String export=System.getenv(stock==null?"CALCITE_TEST_PLAYER_CONTINUITY_EXPORT":"CALCITE_TEST_PLAYER_STOCK_CONTINUITY_EXPORT");
            if(export!=null){var out=Path.of(export);Files.copy(file.resolve(A.id()+".dat"),out.resolve("resumed.dat"));
                Files.copy(prior,out.resolve("departed.dat"));}
            if(stock==null)staleFlush(Files.createDirectory(root.resolve("stale-write-fixture")));
            else dirtyStock(Files.createDirectory(root.resolve("dirty-stock-fixture")),stock);
            System.out.println(stock==null?
                    "Saved player continuity: same UUID refused until drain and pose flush; second encrypted peer retained actual view; first rejoined from saved position and facing.":
                    "Saved stock continuity: same authoritative menu and pose committed to one .dat; encrypted reconnect restores both while a second peer retains Anvil flow.");
        }finally{
            try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void staleFlush(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var disk=Executors.newSingleThreadExecutor()){
            var auth=result(A);
            var lease=world.reservePlayer(auth);
            var prepared=getStorage(disk.submit(lease::prepare));
            var placement=prepared.begin(auth,()->17);
            equal(placement.tick(),PlayerPlacement.State.READY);
            var joined=placement.commit(()->501);
            var motion=new AuthoritativeMovement(prepared.collision(auth,joined),A_SAVED,new AuthoritativeMovement.Angles(35,7));
            var anchor=prepared.realmAnchor(auth,joined);
            var done=new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,
                    motion.snapshot(),Optional.empty(),Optional.of(anchor));
            refused(()->prepared.detachPose(auth,done),"requires the verified player's drain path");
            refused(()->lease.drained(result(B),done),"does not match this admission");
            // Configuration preparation and its final acknowledgement need not be the same object.
            var finalPlay=result(A);
            lease.drained(finalPlay,done);
            refused(()->lease.stageStatistics(finalPlay,"{}"),"drained save");
            refused(()->lease.stageAdvancements(finalPlay,new byte[0]),"drained save");
            lease.stageStatistics(auth,"{}");
            lease.stageAdvancements(auth,new byte[0]);
            refused(()->lease.stageStatistics(auth,"{}"),"drained save");
            // A fixture-only independent writer updates the already-read document before our scoped flush.
            var store=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var expected=PlayerSaveFiles.withPose(store.load(A.id()).orElseThrow().data(),DIMENSION,
                    new Position(-.45,64,-.5),new Rotation(84,3));
            store.save(A.id(),expected);
            getStorage(disk.submit(()->{refused(lease::flush,"changed after pose preparation");return null;}));
            lease.close();
            equal(store.load(A.id()).orElseThrow().data(),expected);
            refused(()->world.reservePlayer(auth),"requires inspection");
            var independent=world.reservePlayer(result(B));
            independent.close();
        }
    }

    private static void dirtyStock(Path root,Map<String,byte[]> fixture)throws Exception{
        SavedWorldStartTest.setUp(root);
        var path=root.resolve("players/data");var initial=StockInventoryTcpTest.player(
                (CompoundTag)NbtCodec.readNetwork(fixture.get("saved-before")),"dirty stock fence");
        var files=new PlayerSaveFiles(path,Clock.systemUTC());files.save(A.id(),initial);
        var untouched=bytesByRelativePath(root);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var disk=Executors.newSingleThreadExecutor()){
            var auth=result(A);
            var lease=world.reservePlayer(auth);
            var prepared=getStorage(disk.submit(lease::prepare));
            var placement=prepared.begin(auth,()->17);
            equal(placement.tick(),PlayerPlacement.State.READY);
            var joined=placement.commit(()->501);
            var motion=new AuthoritativeMovement(prepared.collision(auth,joined),A_SAVED,new AuthoritativeMovement.Angles(35,7));
            motion.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                    new AuthoritativeMovement.Abilities(false,false,.05F),AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
            var anchor=prepared.realmAnchor(auth,joined);
            var done=new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.PEER_EOF,
                    motion.snapshot(),Optional.empty(),Optional.of(anchor));
            var inventory=StockPlayerSlots.restore(joined.savedData());
            var markedCursor=java.util.stream.IntStream.range(9,45).mapToObj(inventory::menuSlot)
                    .filter(Objects::nonNull).findFirst().orElseThrow();
            refused(()->lease.drainedStock(auth,done,inventory,markedCursor),"empty cursor");
            refused(lease::flush,"has not drained");
            checkSavedBytes(root,untouched);
            refused(()->world.reservePlayer(auth),"still in progress");
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registry,Map<String,byte[]> stock)throws Exception{
        var owner=new Owner();var stop=new AtomicBoolean();var peers=new ArrayList<Peer>();
        byte[] initial=feed(root).read(CENTER).orElseThrow().encode(), frontier=feed(root).read(FRONTIER).orElseThrow().encode();
        try(var standard=SavedWorldStart.open(root)){refused(()->standard.reservePlayer(result(A)),"was not enabled");}
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var listener=new ServerSocket();
            var aSocket=new Socket();var bSocket=new Socket();var prematureSocket=new Socket();var reopenedSocket=new Socket();
            var network=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();
            var tick=Executors.newSingleThreadExecutor()){
            refused(()->world.prepare(result(A)),"requires a verified player session");
            var cancel=world.reservePlayer(result(A));cancel.close();
            var unused=world.reservePlayer(result(A));
            SavedWorldStart.Prepared notAdmitted;
            try{
                cancel.close();
                refused(unused::flush,"has not drained");
                notAdmitted=getStorage(storage.submit(unused::prepare));
                refused(cancel::prepare,"already used");
                var otherName=new LoginPackets.Profile(A.id(),"Another",List.of());
                refused(()->world.reservePlayer(result(otherName)),"still in progress");
            }finally{unused.close();}
            refused(()->notAdmitted.begin(result(A),()->17),"is not prepared");
            var a=new Peer(world,registry,owner,A,401,SAVED,false,stock==null?null:stock.get("join"));
            var b=new Peer(world,registry,owner,B,402,ORIGIN_B,false,null);
            var early=new Peer(world,registry,owner,A,403,SAVED,true,null);
            var reopened=new Peer(world,registry,owner,A,404,A_SAVED,false,stock==null?null:stock.get("reconnect"));
            peers.addAll(List.of(a,b,early,reopened));
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(10000);
            var ticking=tick.submit(()->{
                try{
                    while(!stop.get()){
                        for(var p:peers){
                            p.bridge.tick();p.play.tick(System.nanoTime()/1_000_000);
                            if(p.askRegistryChange.compareAndSet(true,false))p.registryChange.set(p.play.requestRegistryReload());
                        }
                        owner.settle();Thread.sleep(3);
                    }
                }finally{
                    for(var p:peers){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}
                    owner.settle();
                }
                return null;
            });
            try{
                var aNetwork=network.submit(()->{a.accept(listener,storage);return null;});
                Client clientA;
                try{clientA=a.join(aSocket,listener,initial,SAVED,new Rotation(-45,12));}
                catch(Exception failed){
                    if(aNetwork.isDone())try{aNetwork.get();}
                    catch(ExecutionException ownerFailure){failed.addSuppressed(ownerFailure.getCause());}
                    throw failed;
                }
                var bNetwork=network.submit(()->{b.accept(listener,storage);return null;});
                var clientB=b.join(bSocket,listener,initial,ORIGIN_B,new Rotation(-45,12));
                until(()->owner.trace.get().members()==2);long retained=owner.trace.get().serial();
                refused(a.reservation.get()::flush,"has not drained");
                refused(()->world.reservePlayer(result(A)),"still in progress");
                if(stock!=null){
                    a.askRegistryChange.set(true);until(()->a.registryChange.get()!=null);equal(a.registryChange.get(),false);
                    clientA.send(stock.get("hotbar-to-main"));clientA.send(stock.get("main-to-hotbar"));
                    for(int slot:new int[]{11,36,44})StockInventoryTcpTest.bytes(clientA.read(),stock.get("repair-slot-"+slot),
                            "original authoritative quick-move repair after slot "+slot);
                    clientA.send(stock.get("stale-transfer"));
                    StockInventoryTcpTest.bytes(clientA.read(),stock.get("stale-full"),"stale quick move resynchronizes exact owner stock");
                    equal(a.stock.actions.get(),3);
                }
                move(clientA,A_SAVED,35,7);
                until(()->a.headless.latest.get().position().equals(A_SAVED));
                aSocket.shutdownOutput();
                equal(a.drained.get(10,TimeUnit.SECONDS).reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                aNetwork.get(10,TimeUnit.SECONDS);
                var leased=a.reservation.get();leased.close();
                until(()->owner.trace.get().members()==1);
                equal(owner.trace.get().serial(),retained);

                // A new encrypted connection offers the same verified profile after EOF but before storage flush.
                var tooSoon=network.submit(()->{early.accept(listener,storage);return null;});
                var earlyClient=early.configure(prematureSocket,listener);
                equal(earlyClient.next(),null);tooSoon.get(10,TimeUnit.SECONDS);
                equal(early.verified.get(),1);equal(early.headless.allocated.get(),0);equal(early.headless.opens.get(),0);
                require(early.occupied.get()!=null&&early.reservation.get()==null,"premature read passed the UUID fence");

                // An unrelated admitted peer still moves into another chunk and reads actual Anvil while A is pending.
                move(clientB,B_MOVED,61,2);
                until(()->b.headless.latest.get().position().equals(B_MOVED));
                readFrontier(clientB,frontier);
                equal(owner.trace.get().serial(),retained);
                getStorage(storage.submit(()->{leased.flush();return null;}));
                refused(leased::flush,"has not drained");

                var newNetwork=network.submit(()->{reopened.accept(listener,storage);return null;});
                var newClient=reopened.join(reopenedSocket,listener,initial,A_SAVED,new Rotation(35,7));
                until(()->owner.trace.get().members()==2);equal(owner.trace.get().serial(),retained);
                leased.close();refused(()->world.reservePlayer(result(A)),"still in progress");
                // Reject a bad Play body after reopen: that second close must not replace either player save.
                terminateMalformed(newClient,reopened,newNetwork);
                terminateMalformed(clientB,b,bNetwork);
                for(var p:List.of(reopened,b))getStorage(storage.submit(()->{p.reservation.get().flush();return null;}));
                until(()->owner.trace.get().members()==0&&owner.trace.get().serial()==-1);
            }finally{stop.set(true);ticking.get(10,TimeUnit.SECONDS);for(var p:peers)p.bridge.close();}
        }
    }

    private static void terminateMalformed(Client client,Peer peer,Future<?> transport)throws Exception{
        client.send(new byte[]{(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,0x01});
        var done=peer.drained.get(10,TimeUnit.SECONDS);
        // A deliberately unverifiable close cannot make the optional pose write.
        require(done.reason()==BoundedPlayTranscript.CloseReason.TRANSPORT_FAILURE||
                done.reason()==BoundedPlayTranscript.CloseReason.REJECTED_PACKET,"expected failed close, was "+done.reason());
        try{transport.get(10,TimeUnit.SECONDS);}catch(ExecutionException expected){require(expected.getCause() instanceof IOException,"wrong malformed close failure");}
    }
    private static void readFrontier(Client c,byte[] expected)throws Exception{
        equal(PlayWorldPackets.readChunkCenter(c.read()),new PlayWorldPackets.ChunkCenter(0,-1));
        for(int z=-4;z<=2;z++){
            var reader=new PacketReader(c.read());
            equal(reader.varInt(),PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"forget_level_chunk"));
            equal(ChunkPos.unpack(reader.i64()),new ChunkPos(-4,z));reader.finish();
        }
        c.send(PlayWorldPackets.writeBatchAcknowledged(30));
        PlayWorldPackets.readBatchStart(c.read());
        require(Arrays.equals(c.read(),expected),"second peer lost its actual Anvil frontier stream while first player drained");
        equal(PlayWorldPackets.readBatchFinish(c.read()),1);
    }
    private static Result result(LoginPackets.Profile p){return new Result(p,ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);}
    private static Position position(Vec3 p){return new Position(p.x(),p.y(),p.z());}
    private static void move(Client c,Vec3 p,float yaw,float pitch)throws Exception{
        c.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(p.x(),p.y(),p.z(),yaw,pitch,1)));
        c.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
    }
    @FunctionalInterface private interface Checked {void run()throws IOException;}
    private static void refused(Checked work,String detail)throws IOException{
        try{work.run();throw new AssertionError("operation bypassed continuity lease: "+detail);}
        catch(IOException expected){require(expected.getMessage().contains(detail),"wrong continuity refusal: "+expected);}
    }
    private static <T>T getStorage(Future<T> future)throws IOException{
        try{return future.get(10,TimeUnit.SECONDS);}
        catch(ExecutionException failed){throw new IOException("player storage lane failed",failed.getCause());}
        catch(TimeoutException delayed){throw new IOException("player storage lane timeout",delayed);}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new InterruptedIOException("player storage lane interrupted");}
    }
}
