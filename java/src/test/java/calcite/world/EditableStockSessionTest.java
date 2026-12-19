package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.*;
import calcite.game.PlayerBlockUse.Hand;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class EditableStockSessionTest {
    private static final String EDIT="fixture:deep", OTHER="minecraft:overworld";
    private static final LoginPackets.Profile A=SavedRealmTransferTest.PROFILE,
            B=new LoginPackets.Profile(new UUID(881,2),"SecondRealm",List.of()),
            C=new LoginPackets.Profile(new UUID(881,3),"Contender",List.of());
    private static final Vec3 OTHER_POS=new Vec3(8.5,64,8.5), MOVED=new Vec3(-.35,64,-.5),
            TRY_BLOCK=new Vec3(-2.5,64,-1.5);
    private static final BlockPos SUPPORT=new BlockPos(-3,63,-2),TARGET=new BlockPos(-3,64,-2), LIGHT=new BlockPos(-4,64,-2);

    private static final class Owners {
        final Map<String,SavedDistanceOwner> graphs=new HashMap<>();
        final AtomicReference<Map<String,SavedDistanceOwner.Levels>> state=new AtomicReference<>(Map.of());
        DistanceRoute enter(SavedWorldStart.Prepared checked,PlayerPlacement.Join joined)throws IOException{
            var graph=graphs.get(joined.dimension());
            if(graph==null||graph.members()==0){
                graph=new SavedDistanceOwner(checked,joined,2,2,true);graphs.put(joined.dimension(),graph);
                return new DistanceRoute(graph,graph.member());
            }
            return new DistanceRoute(graph,graph.member(checked,joined));
        }
        void settle(){
            var live=new HashMap<String,SavedDistanceOwner.Levels>();
            for(var e:graphs.entrySet()){
                e.getValue().settleBetweenTicks();
                if(e.getValue().members()==0)e.getValue().reclaimUnloaded();
                else live.put(e.getKey(),e.getValue().levels(e.getKey().equals(EDIT)?CENTER:new ChunkPos(0,0)));
            }
            state.set(Map.copyOf(live));
        }
    }

    private static final class Peer implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host{
        final Headless base;
        final SavedWorldStart world;
        final PinnedVanillaRegistrySnapshot registry;
        final LoginPackets.Profile profile;
        final int entity;
        final UUID nonce;
        final String realm;
        final Vec3 origin;
        final boolean edits, hasStock;
        final ConfigSpawnBridge bridge;
        final BoundedPlayTranscript play;
        final CompletableFuture<BoundedPlayTranscript.CloseInfo> closed=new CompletableFuture<>();
        final AtomicInteger placed=new AtomicInteger();
        final AtomicReference<List<ChunkPacket.LightUpdate>> editedLayers=new AtomicReference<>();
        final AtomicReference<SavedWorldStart.PlayerSession> lease=new AtomicReference<>();
        StockInventoryTcpTest.StockOwner stock;
        StockHeldPlacement placement;
        SavedWorldStart.EditableCohort cohort;

        Peer(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,Owners owners,LoginPackets.Profile profile,int entity,
             String realm,Vec3 origin,boolean edits,boolean hasStock){
            this.world=world;this.registry=registry;this.profile=profile;this.realm=realm;this.origin=origin;
            this.entity=entity;this.edits=edits;this.hasStock=hasStock;nonce=new UUID(881,entity);
            base=new Headless(world,registry,profile,null,owners::enter,entity,origin);
            base.enableFixturePreparedMotion();
            bridge=new ConfigSpawnBridge(this,1,Duration.ofSeconds(8));
            play=new BoundedPlayTranscript(this,24,4,Duration.ofSeconds(5));
        }
        public PlayerPlacement begin(Result auth)throws IOException{return base.begin(auth);}
        public void recheckAdmission(Result auth){base.recheckAdmission(auth);}
        public int nextEntityId(){return base.nextEntityId();}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            var boot=base.bootstrap(auth,joined);
            if(hasStock){
                stock=new StockInventoryTcpTest.StockOwner(StockPlayerSlots.restore(joined.savedData()),base::inventoryReady,false,null);
                var old=base.tail;
                var envelope=new PlayLevelInfoPackets.Content(0,stock.initial.state(),old.inventory().slots(),old.inventory().carried());
                base.tail=new PlayPreChunkJoin(old.others(),old.self(),old.border(),old.time(),old.spawn(),old.weather(),old.ticking(),
                        old.steps(),old.view(),old.postEffects(),envelope);
            }
            if(edits){
                cohort=base.ready.get().prepared().editable(auth,joined);
                placement=new StockHeldPlacement(stock.items,joined.selectedSlot(),cohort.lighting(),(click,to,shape)->to.equals(TARGET)
                        && BlockPos.unpack(click.hit().pos().pack()).equals(SUPPORT));
            }
            return boot;
        }
        public BoundedPlayTranscript.Session open(Result auth)throws IOException{
            if(!edits)return base.open(auth,stock==null?null:stock.route(),null,null,true);
            var held=new PlayHeldIngress(entity,effects->new PlayerHeldInput<>(new PlayerHeldInput.World<StockHeldPlacement.Held>(){
                public int selectedSlot(){return placement.selected();}
                public void selectSlot(int slot){require(placement.select(slot),"accepted invalid slot");}
                public void advanceHandEpoch(){}
                public Hand usedItemHand(){return Hand.MAIN;}
                public void stopUsing(){}
                public boolean clientLoaded(){return base.inventoryReady();}
                public void rememberInput(int flags){}
                public boolean sneaking(){return false;}
                public void setSneaking(boolean down){}
                public void acted(){}
                public void resetAttackStrength(){}
                public int entityId(){return entity;}
                public StockHeldPlacement.Held markedHeld(Hand hand){return placement.held(hand);}
                public Tag animationComponent(Hand hand,String key){return null;}
                public void sendHeldSlot(int slot){effects.correctSelected(slot);}
                public void sendSwing(int id,Hand hand,PlayerHeldInput.Animation animation,boolean self){effects.swing(id,hand,animation,self);}
            }),ignored->List.of());
            return base.open(auth,stock.route(),held,PlayDigIngress.savedPlacement(cohort,this::placement),true);
        }
        private PlayerBlockUse<StockHeldPlacement.Held,Void> placement(PlayDigIngress.Effects effects){
            return new PlayerBlockUse<>(new PlayerBlockUse.World<>(){
                public PlayerBlockUse.View player(){
                    var p=Objects.requireNonNull(base.latest.get());
                    return new PlayerBlockUse.View(2,p.loaded(),p.position(),p.profile().body().pose(),p.profile().body().scale(),
                            4.5,p.profile().mode(),p.awaitingTeleport(),false,false);
                }
                public StockHeldPlacement.Held held(Hand hand){return placement.held(hand);}
                public OptionalInt blockAt(int dim,calcite.game.BlockPos p){
                    var at=BlockPos.unpack(p.pack());
                    return dim==2&&at.chunk().equals(CENTER)&&at.y()>=0&&at.y()<256?
                            OptionalInt.of(cohort.lighting().blockState(at)):OptionalInt.empty();
                }
                public int minimumY(int dim){return 0;}
                public int maximumY(int dim){return 255;}
                public String itemId(StockHeldPlacement.Held held){return StockItemData.name(held.stack().item());}
                public Void preparePlacement(PlayerBlockUse.Interaction<StockHeldPlacement.Held> click){return null;}
                public PlayerBlockUse.BlockResult useWithItem(PlayerBlockUse.Interaction<StockHeldPlacement.Held> click,Void p,PlayerBlockUse.Effects<StockHeldPlacement.Held> e){
                    return PlayerBlockUse.BlockResult.PASS;
                }
                public PlayerBlockUse.BlockResult useWithoutItem(PlayerBlockUse.Interaction<StockHeldPlacement.Held> click,Void p,PlayerBlockUse.Effects<StockHeldPlacement.Held> e){
                    return PlayerBlockUse.BlockResult.PASS;
                }
                public boolean useItem(PlayerBlockUse.Interaction<StockHeldPlacement.Held> click,Void p,PlayerBlockUse.Effects<StockHeldPlacement.Held> e){
                    var edit=placement.place(click,player());
                    if(edit.isEmpty())return false;
                    placed.incrementAndGet();effects.edited(edit.orElseThrow());
                    editedLayers.set(edit.orElseThrow().light());return true;
                }
                public boolean blockItem(StockHeldPlacement.Held held){return placement.supports(held);}
                public void sendBlockIn(int dim,calcite.game.BlockPos p){blockAt(dim,p).ifPresent(v->effects.correct(BlockPos.unpack(p.pack()),v));}
                public void acknowledge(int sequence){effects.acknowledge(sequence);}
            });
        }
        public void closed(Result auth,BoundedPlayTranscript.CloseInfo close)throws IOException{
            base.closed(auth,close);
            try{
                if(edits)lease.get().drainedEditedStock(auth,close,stock.items,stock.carried(),placement.selected());
                else if(hasStock)lease.get().drainedStock(auth,close,stock.items,stock.carried());
                else lease.get().drained(auth,close);
                closed.complete(close);
            }catch(IOException|RuntimeException e){closed.completeExceptionally(e);throw e;}
        }
        void accept(ServerSocket listener,ExecutorService disk)throws Exception{
            try(var sock=listener.accept()){
                sock.setSoTimeout(10000);var in=sock.getInputStream();
                equal(MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(in)).intent(),MinecraftProtocol.Intent.LOGIN);
                var session=new LoginConfigurationSession((name,digest,ip)->{
                    require(ip.isLoopbackAddress()&&name.equals(profile.name())&&digest.matches("[0-9A-V]{40}"),"fixture authority");
                    return Optional.of(profile);
                },world.configuration(registry,"editable-stock-fixture"),nonce,32,true);
                session.runWithPlayConversation(in,sock.getOutputStream(),sock.getInetAddress(),r->{
                    var authority=edits?world.reserveEditablePlayer(r):world.reservePlayer(r);
                    lease.set(authority);
                    try{
                        base.ready.set(new Ready(get(disk.submit(authority::prepare)),null));
                        var spawn=bridge.prepare(r);
                        return new LoginConfigurationSession.PreparedSpawn(){
                            public PlayJoinBootstrap.Bootstrap admit(Result ready)throws IOException{return spawn.admit(ready);}
                            public Optional<PlayPreChunkJoin> preChunkTail(Result ready){return Optional.of(base.tail);}
                            public Optional<PlayContainerPackets.ContentUpdate<Stack>> preChunkStockInventory(Result ready){
                                return stock==null?Optional.empty():Optional.of(stock.initial);
                            }
                            public void close()throws IOException{try{spawn.close();}finally{authority.close();}}
                        };
                    }catch(IOException|RuntimeException failure){authority.close();throw failure;}
                },(r,wire)->play.run(r,new BoundedPlayTranscript.PacketChannel(){
                    public byte[] receive()throws IOException{return wire.receive();}
                    public void send(byte[] body)throws IOException{wire.send(body);}
                    public void stopReading()throws IOException{if(!sock.isInputShutdown())sock.shutdownInput();}
                }));
            }
        }
        Client join(Socket socket,ServerSocket listener,byte[] expected,int selected)throws Exception{
            socket.connect(listener.getLocalSocketAddress(),6000);socket.setSoTimeout(10000);
            var client=new Client(socket);
            client.configure(profile,listener.getLocalPort(),C.id(),nonce);
            exact(client.read(),ConfigurationPackets.finish());client.send(ConfigurationPackets.acceptedFinish());
            PlayJoinBootstrap.PlayerPosition warp=null;
            for(var packet:PLAY_ORDER){
                var body=client.read();equal(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt()),packet);
                switch(packet){
                    case "login" -> {var login=PlayJoinPackets.readLogin(body);equal(login.spawn().dimension(),realm);equal(login.entityId(),entity);}
                    case "set_held_slot" -> equal(PlayJoinPackets.readHeldSlot(body),selected);
                    case "player_position" -> {
                        warp=PlayJoinBootstrap.readPosition(body);equal(new Vec3(warp.x(),warp.y(),warp.z()),origin);
                    }
                    case "container_set_content" -> {
                        if(hasStock){
                            var decoded=PlayContainerPackets.readContent(body,ScalarItemStacks.builtin().stockLiteralCodec());
                            equal(decoded.slots().get(38).count(),edits?2:1);
                        }
                    }
                    default -> {}
                }
            }
            PlayWorldPackets.readBatchStart(client.read());exact(client.read(),expected);
            equal(PlayWorldPackets.readBatchFinish(client.read()),1);
            ack(client,Objects.requireNonNull(warp));client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            until(()->base.latest.get()!=null&&base.latest.get().loaded()&&!base.latest.get().awaitingTeleport());
            return client;
        }
    }

    public static void main(String[] args)throws Exception{
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var stock=vectors("native");var calcite=vectors("calcite");
        for(String key:List.of("placed","support","consumed-slot","ack-23","stock-after"))exact(stock.get(key),calcite.get(key));
        var reg=PinnedVanillaRegistrySnapshot.load(Path.of(registry));
        Path dir=Files.createTempDirectory("calcite-editable-stock-session");
        try{run(Files.createDirectory(dir.resolve("positive")),reg,stock,false);run(Files.createDirectory(dir.resolve("stale")),reg,stock,true);}
        finally{try(var walk=Files.walk(dir)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Editable stock session: real selected-hand edit and live collision, other realm continues, exact Anvil plus held stock/pose reopened, stale write fenced.");
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot reg,Map<String,byte[]> nativeBody,boolean stale)throws Exception{
        SavedWorldStartTest.setUp(root);seed(root,SUPPORT);seed(root,new BlockPos(-1,63,-1));var store=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var stock=new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(NbtCodec.readNetwork(nativeBody.get("stock-before"))))));
        store.save(A.id(),StockInventoryTcpTest.player(stock,"editable stock continuity"));
        store.save(C.id(),StockInventoryTcpTest.player(stock,"contender"));
        store.save(B.id(),PlayerSaveFiles.withPose(new CompoundTag(Map.of("SelectedItemSlot",new IntTag(5))),
                OTHER,new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0)));
        byte[] source=feed(root).read(CENTER).orElseThrow().encode();
        byte[] other=SavedRealmTransferTest.feed(root,OTHER).read(new ChunkPos(0,0)).orElseThrow().encode();
        byte[] oldPlayer=Files.readAllBytes(root.resolve("players/data/"+A.id()+".dat"));
        var stop=new AtomicBoolean();var owners=new Owners();
        try(var world=SavedWorldStart.openWithEditablePlayerContinuity(root);var server=new ServerSocket();
            var sa=new Socket();var sb=new Socket();var sn=new Socket();var disk=Executors.newSingleThreadExecutor();
            var sockets=Executors.newVirtualThreadPerTaskExecutor();var ticks=Executors.newSingleThreadExecutor()){
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));server.setSoTimeout(9000);
            var a=new Peer(world,reg,owners,A,851,EDIT,SAVED,true,true);
            var b=new Peer(world,reg,owners,B,852,OTHER,OTHER_POS,false,false);
            var again=new Peer(world,reg,owners,A,853,EDIT,MOVED,false,true);
            var peers=List.of(a,b,again);
            Future<?> ticking=ticks.submit(()->{
                try{while(!stop.get()){
                    for(var p:peers){p.bridge.tick();p.play.tick(System.nanoTime()/1_000_000);}
                    owners.settle();Thread.sleep(3);
                }}finally{
                    for(var p:peers){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}
                    owners.settle();
                }
                return null;
            });
            try{
                var aNet=sockets.submit(()->{a.accept(server,disk);return null;});
                var ca=a.join(sa,server,source,5);
                var bNet=sockets.submit(()->{b.accept(server,disk);return null;});
                var cb=b.join(sb,server,other,5);
                try{until(()->owners.state.get().size()==2);}
                catch(AssertionError fail){
                    fail.addSuppressed(new IOException("graphs="+owners.state.get()+" A="+a.base.closed.get()+" B="+b.base.closed.get()));
                    if(ticking.isDone())try{ticking.get();}catch(ExecutionException tickError){fail.addSuppressed(tickError.getCause());}
                    throw fail;
                }
                long bSerial=owners.state.get().get(OTHER).holder().orElseThrow().serial();
                fenced(world,disk,C,true);fenced(world,disk,C,false);
                ca.send(nativeBody.get("select"));ca.send(nativeBody.get("use-23"));
                exact(ca.read(),nativeBody.get("placed"));
                var lightBody=ca.read();equal(ChunkPacket.LightUpdate.decode(lightBody).position(),CENTER);
                exact(ca.read(),nativeBody.get("support"));exact(ca.read(),nativeBody.get("placed"));
                exact(ca.read(),nativeBody.get("consumed-slot"));exact(ca.read(),nativeBody.get("ack-23"));
                equal(a.placed.get(),1);
                exact(feed(root).read(CENTER).orElseThrow().encode(),source);
                move(ca,TRY_BLOCK,0,0);
                until(()->a.base.movement.get()!=null&&a.base.movement.get().outcome()==AuthoritativeMovement.Outcome.BLOCKED);
                var correction=PlayJoinBootstrap.readPosition(ca.read());ack(ca,correction);
                move(ca,MOVED,37,12);
                until(()->a.base.latest.get().position().equals(MOVED));
                readLateNeighbor(ca,a.editedLayers.get(),root);
                var otherMove=new Vec3(8.56,64,8.5);move(cb,otherMove,8,1);
                until(()->b.base.latest.get().position().equals(otherMove));
                equal(owners.state.get().get(OTHER).holder().orElseThrow().serial(),bSerial);
                sa.shutdownOutput();equal(a.closed.get(8,TimeUnit.SECONDS).reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                aNet.get(8,TimeUnit.SECONDS);
                fenced(world,disk,C,true);
                if(stale){
                    seed(root,new BlockPos(-5,63,-4));var afterExternalWrite=bytesByRelativePath(root);
                    get(disk.submit(()->{refused(a.lease.get()::flush,"no longer matches");return null;}));
                    refused(a.lease.get()::flush,"has not drained");
                    refused(()->world.reservePlayer(result(A)),"still in progress");
                    fenced(world,disk,C,true);checkSavedBytes(root,afterExternalWrite);
                }else{
                    get(disk.submit(()->{a.lease.get().flush();return null;}));
                    var persisted=store.load(A.id()).orElseThrow().data();
                    exact(NbtCodec.writeNetwork(((ListTag)persisted.children().get("Inventory")).elements().getFirst()),nativeBody.get("stock-after"));
                    equal(persisted.children().get("SelectedItemSlot"),new IntTag(2));
                    equal(SavedPlayerPosition.read(persisted).rotation(),Optional.of(new SavedPlayerPosition.Rotation(37,12)));
                    exact(Files.readAllBytes(root.resolve("players/data/"+A.id()+".dat_old")),oldPlayer);
                    var lit=SavedLightingWorld.open(feed(root),CENTER).orElseThrow();
                    equal(lit.blockState(TARGET),((PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(nativeBody.get("placed"))).stateId());
                    equal(lit.lightValue(false,LIGHT),14);
                    exact(new ChunkPacket.LightUpdate(CENTER,lit.snapshot(CENTER).orElseThrow().light()).encode(),lightBody);
                    var newNet=sockets.submit(()->{again.accept(server,disk);return null;});
                    again.join(sn,server,feed(root).read(CENTER).orElseThrow().encode(),2);
                    sn.shutdownOutput();newNet.get(8,TimeUnit.SECONDS);
                }
                exact(SavedRealmTransferTest.feed(root,OTHER).read(new ChunkPos(0,0)).orElseThrow().encode(),other);
                require(b.play.connected(),"unrelated realm disconnected during edit persistence");
                equal(owners.state.get().get(OTHER).holder().orElseThrow().serial(),bSerial);
                sb.shutdownOutput();bNet.get(8,TimeUnit.SECONDS);
                until(()->owners.state.get().isEmpty());
            }finally{stop.set(true);ticking.get(8,TimeUnit.SECONDS);}
        }
    }

    private static void readLateNeighbor(Client client,List<ChunkPacket.LightUpdate> updates,Path root)throws Exception{
        var edits=new HashMap<ChunkPos,ChunkPacket.LightUpdate>();
        for(var update:updates)if(!update.position().equals(CENTER))edits.put(update.position(),update);
        require(!edits.isEmpty(),"fixture placement changed no neighboring light");
        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
        for(int i=0;i<64;i++){
            var body=client.read();var type=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                    new PacketReader(body).varInt());
            if(type.equals("level_chunk_with_light")){
                var chunk=ChunkPacket.decode(body);var expected=edits.get(chunk.position());
                if(expected!=null){
                    exact(new ChunkPacket.LightUpdate(chunk.position(),chunk.light()).encode(),expected.encode());
                    require(!Arrays.equals(body,feed(root).read(chunk.position()).orElseThrow().encode()),
                            "newly streamed neighbor came from stale disk projection");
                    return;
                }
            }else if(type.equals("chunk_batch_finished"))client.send(PlayWorldPackets.writeBatchAcknowledged(25));
        }
        throw new AssertionError("no changed saved neighbor streamed after placement");
    }

    private static void fenced(SavedWorldStart world,ExecutorService disk,LoginPackets.Profile p,boolean edit)throws IOException{
        try(var lease=edit?world.reserveEditablePlayer(result(p)):world.reservePlayer(result(p))){
            refused(()->get(disk.submit(lease::prepare)),"conflicting edit owner");
        }
    }
    private static Result result(LoginPackets.Profile p){return new Result(p,ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);}
    private static void seed(Path root,BlockPos support)throws Exception{
        var path=root.resolve("dimensions/fixture/deep/region");var states=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var file=AnvilRegionFile.open(path,CENTER.regionX(),CENTER.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();var floor=doc.section(3).orElseThrow();
            var blocks=floor.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            blocks.set(support.x()&15,support.y()&15,support.z()&15,1);
            doc.withSection(floor.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks)).writeTo(file,AnvilCompression.DEFLATE,81);
        }
    }
    private static Map<String,byte[]> vectors(String source)throws IOException{
        String res="/calcite/world/stock-held-placement-"+source+"-26.4.1.tsv";
        var out=new HashMap<String,byte[]>();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(EditableStockSessionTest.class.getResourceAsStream(res)),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                if(line.startsWith("#"))continue;var parts=line.split("\t",-1);out.put(parts[0],HexFormat.of().parseHex(parts[1]));
            }
        }
        return out;
    }
    private static void exact(byte[] got,byte[] expected){StockInventoryTcpTest.bytes(got,expected,"native or saved edit projection");}
    @FunctionalInterface private interface Io {void run()throws IOException;}
    private static void refused(Io run,String wanted)throws IOException{
        try{run.run();throw new AssertionError("missing denial "+wanted);}
        catch(IOException failure){require(failure.getMessage().contains(wanted),"wrong denial: "+failure);}
    }
    private static <T>T get(Future<T> f)throws IOException{
        try{return f.get(8,TimeUnit.SECONDS);}
        catch(ExecutionException e){if(e.getCause() instanceof IOException io)throw io;throw new IOException("storage lane",e.getCause());}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
        catch(TimeoutException e){throw new IOException("storage lane timeout",e);}
    }
}
