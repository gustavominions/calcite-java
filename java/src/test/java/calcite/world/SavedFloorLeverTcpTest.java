package calcite.world;

import calcite.game.PlayerBlockUse;
import calcite.game.PlayerBlockUse.BlockResult;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.PlayDigIngress;
import calcite.runtime.PlayHeldIngress;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedFloorLeverUse;
import calcite.runtime.SavedOakGateUse;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.world.SavedWorldTcpAdmissionTest.equal;
import static calcite.world.SavedWorldTcpAdmissionTest.require;
import static calcite.world.StockInventoryTcpTest.bytes;
import static calcite.world.StockInventoryTcpTest.player;

public final class SavedFloorLeverTcpTest {
    private static final LoginPackets.Profile OWNER=new LoginPackets.Profile(new UUID(712,1),"FloorLeverOwner",List.of());
    private static final UUID OTHER=new UUID(712,2);
    private static final ChunkPos CENTER=SavedWorldTcpAdmissionTest.CENTER;
    private static final BlockPos LEVER=new BlockPos(-4,64,-3),GATE=new BlockPos(-2,64,-6),
            BLOCKED=new BlockPos(-1,64,-4), LAMP=new BlockPos(-1,65,-4);

    public static void main(String[] args)throws Exception{
        var official=load("native");
        equal(load("calcite"),official);
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){
            System.out.println("Saved floor lever witnesses matched; TCP skipped without verified local registry.");
            System.out.println("ok");
            return;
        }
        Path root=Files.createTempDirectory("coherent-saved-floor-lever");
        try{
            var pinned=PinnedVanillaRegistrySnapshot.load(Path.of(registry));
            var folder=root.resolve("dimensions/fixture/deep/region");
            SavedWorldStartTest.setUp(root);
            seed(folder,official);
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var paper=new CompoundTag(Map.of("id",new StringTag("minecraft:paper"),"count",new IntTag(1),"Slot",new ByteTag((byte)2)));
            var initial=new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(paper))));
            files.save(OWNER.id(),player(initial,"lever-owner"));
            files.save(OTHER,player(new CompoundTag(Map.of()),"claimed-only"));
            var privateOther=root.resolve("players/data/"+OTHER+".dat");
            byte[] originalOther=Files.readAllBytes(privateOther);
            if(args.length==1&&args[0].equals("--about")){
                for(String kind:List.of("control","brand","mod")){
                    seedTwo(folder,official);
                    aboutPhase(root,pinned,files,official,kind);
                }
                System.out.println("CAL-3047 actual two isolated physical levers: both positive, before brand/mod duplicate kept, after refused, exact escaped log and cold Anvil");
                return;
            }
            phase(root,pinned,files,official,false);
            var afterFirst=SavedLightingWorld.open(SavedWorldTcpAdmissionTest.feed(root),CENTER).orElseThrow();
            equal(afterFirst.blockState(LEVER),state(official,"edit-80"));
            equal(afterFirst.blockState(GATE),state(official,"gate-open"));
            phase(root,pinned,files,official,true);
            var afterSecond=SavedLightingWorld.open(SavedWorldTcpAdmissionTest.feed(root),CENTER).orElseThrow();
            equal(afterSecond.blockState(LEVER),state(official,"lever-off"));
            equal(afterSecond.blockState(GATE),state(official,"gate-open"));
            equal(afterSecond.blockState(BLOCKED),state(official,"blocked-off"));
            equal(afterSecond.blockState(LAMP),lamp());
            var ownerAfter=files.load(OWNER.id()).orElseThrow().data();
            equal(ownerAfter.children().get("Inventory"),initial.children().get("Inventory"));
            equal(ownerAfter.children().get("SelectedItemSlot"),new IntTag(5));
            equal(ownerAfter.children().get("FixtureOwner"),new StringTag("lever-owner"));
            bytes(Files.readAllBytes(privateOther),originalOther,"claimed UUID's save remained untouched");
        }finally{
            try(var all=Files.walk(root)){
                for(var path:all.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("Saved floor lever TCP: selected empty hand, shared gate, native lever notice and click, encrypted reopen of saved states.");
    }

    /** Physical native-style ordered About regression using the actual
     * saved lever owner and the already verified encrypted connection. */
    private static void aboutPhase(Path root,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles players,
                                   Map<String,String> rows,String kind)throws Exception{
        Path folder=root.resolve("dimensions/fixture/deep/region");
        var feed=SavedWorldTcpAdmissionTest.feed(root);byte[] expectedChunk=feed.read(CENTER).orElseThrow().encode();
        boolean reject=!kind.equals("control");
        String reason=kind.equals("brand")?"Brand already set to old\\u{D}brand":
                "Duplicate mod property: test:a/key:v, old: old\\u{D}value, new: new\\u{A}value\\u{1B}";
        String packetName=kind.equals("brand")?"ServerboundCustomPayloadPacket[payload=BrandPayload[brand=new\\u{A}brand\\u{1B}]]":
                "serverbound/minecraft:custom_payload";
        var previous=System.err;var log=new java.io.ByteArrayOutputStream();
        try(var capture=new java.io.PrintStream(log,true,StandardCharsets.UTF_8);
            var world=SavedWorldStart.open(root);var listener=new ServerSocket();
            var peers=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();
            var coordinator=Executors.newSingleThreadExecutor()){
            System.setErr(capture);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(9000);
            var stop=new AtomicBoolean();var ready=new CompletableFuture<Peer>();var ops=new LinkedBlockingQueue<Runnable>();
            var owner=coordinator.submit(()->{
                Peer peer=null;
                try{
                    var lighting=SavedLightingWorld.open(feed,CENTER).orElseThrow();
                    peer=new Peer(root,world,registry,players,storage,lighting,930);
                    if(reject)peer.expected=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                    ready.complete(peer);
                    while(!stop.get()){
                        peer.spawn.tick();peer.play.tick(System.nanoTime()/1_000_000);
                        for(Runnable task;(task=ops.poll())!=null;)task.run();
                        Thread.sleep(2);
                    }
                }catch(Exception failure){ready.completeExceptionally(failure);throw failure;}
                finally{if(peer!=null){peer.play.shutdownOnCoordinator();peer.spawn.shutdownOnCoordinator();}}
                return null;
            });
            try{
                var peer=ready.get(8,TimeUnit.SECONDS);
                try(var client=new StockInventoryTcpTest.Client(listener,peers,peer,OTHER,expectedChunk,null)){
                    if(reject)client.wire.send(about(kind,false));
                    client.wire.send(hex(rows,"use-80"));
                    if(reject)client.wire.send(about(kind,true));
                    byte[] second=hex(rows,"use-78");second[second.length-1]=81;
                    client.wire.send(second);
                    if(reject){
                        boolean disconnected=false;
                        for(int i=0;i<32;i++){
                            byte[] frame=client.wire.read();var id=new calcite.wire.PacketReader(frame).varInt();
                            if(calcite.wire.PacketRegistry.name(calcite.wire.MinecraftProtocol.State.PLAY,
                                    calcite.wire.PacketRegistry.Direction.CLIENTBOUND,id).equals("disconnect")){
                                var why=(CompoundTag)calcite.wire.ConnectionPackets.readDisconnect(calcite.wire.MinecraftProtocol.State.PLAY,frame);
                                equal(why.children().get("translate"),new StringTag("disconnect.packetError"));disconnected=true;break;
                            }
                        }
                        require(disconnected,"native terminal not seen");
                        try{client.result.get(8,TimeUnit.SECONDS);throw new AssertionError("duplicate did not reject");}
                        catch(java.util.concurrent.ExecutionException rejected){
                            require(rejected.getCause() instanceof calcite.wire.ProtocolException,"expected actual debug exception");
                            equal(rejected.getCause().getMessage(),reason);
                        }
                        require(client.wire.next()==null,"later packet appeared after terminal");
                        SavedWorldTcpAdmissionTest.until(()->peer.base.closed.get()!=null);
                        equal(peer.base.closed.get().failure().orElseThrow().getMessage(),reason);
                        equal(peer.leverCount.get(),1);
                    }else{
                        SavedWorldTcpAdmissionTest.until(()->peer.leverCount.get()==2);
                        client.socket.shutdownOutput();equal(client.result.get(8,TimeUnit.SECONDS).profile(),OWNER);
                    }
                    var plan=new CompletableFuture<SavedWorldWritePlan>();
                    ops.add(()->{try{plan.complete(peer.lighting.prepareSave());}catch(IOException e){plan.completeExceptionally(e);}});
                    save(folder,plan.get(8,TimeUnit.SECONDS));
                }
            }finally{stop.set(true);owner.get(8,TimeUnit.SECONDS);}
        }finally{System.setErr(previous);}
        var stored=SavedLightingWorld.open(SavedWorldTcpAdmissionTest.feed(root),CENTER).orElseThrow();
        int on=state(rows,"edit-80"),off=state(rows,"lever-off");
        equal(stored.blockState(LEVER),on);equal(stored.blockState(BLOCKED),reject?off:on);
        if(reject){
            String exact="Failed to handle packet "+packetName+", suppressing error\njava.lang.IllegalStateException: "+reason;
            String logs=log.toString(StandardCharsets.UTF_8).replace("\r\n","\n");
            require(logs.contains(exact+"\n")&&logs.indexOf(exact)==logs.lastIndexOf(exact),logs);
            require(logs.contains(OWNER.name()+" lost connection: Network Protocol Error\n"),logs);
        }else require(!log.toString(StandardCharsets.UTF_8).contains("Failed to handle packet"),"positive control emitted state error");
    }
    private static byte[] about(String kind,boolean duplicate)throws Exception{
        var w=new calcite.wire.PacketWriter();
        String name;
        if(kind.equals("brand")){name="minecraft:brand";w.string(duplicate?"new\nbrand\u001b":"old\rbrand",32767);}
        else{name="minecraft:mod_list";w.varInt(1).string("test:a",256).varInt(1).string("key:v",64)
                .string(duplicate?"new\nvalue\u001b":"old\rvalue",128);}
        return calcite.wire.ConfigurationPackets.writeCustomPayload(calcite.wire.MinecraftProtocol.State.PLAY,
                calcite.wire.PacketRegistry.Direction.SERVERBOUND,name,w.toByteArray());
    }
    private static void seedTwo(Path folder,Map<String,String> rows)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var f=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(f,CENTER).orElseThrow();
            var stone=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            stone.set(15,15,15,1); // actual saved player's support, outside both proofs
            for(var at:List.of(LEVER,BLOCKED)){
                stone.set(at.x()&15,15,at.z()&15,1);
                states.set(at.x()&15,0,at.z()&15,state(rows,"lever-off"));
            }
            doc.withSection(doc.section(3).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,stone))
                    .withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,states))
                    .writeTo(f,AnvilCompression.DEFLATE,84);
        }
    }

    private static void phase(Path root,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles players,
                              Map<String,String> nativeRows,boolean reconnect)throws Exception{
        Path folder=root.resolve("dimensions/fixture/deep/region");
        var feed=SavedWorldTcpAdmissionTest.feed(root);
        byte[] expectedChunk=feed.read(CENTER).orElseThrow().encode();
        try(var world=SavedWorldStart.open(root);var listener=new ServerSocket();
            var peers=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();
            var coordinator=Executors.newSingleThreadExecutor()){
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(),"authored-only lever socket");
            var stop=new AtomicBoolean();
            var ready=new CompletableFuture<Peer>();
            var ops=new LinkedBlockingQueue<Runnable>();
            var owner=coordinator.submit(()->{
                Peer peer=null;
                try{
                    var view=SavedLightingWorld.open(feed,CENTER).orElseThrow();
                    equal(view.blockState(LEVER),state(nativeRows,reconnect?"edit-80":"lever-off"));
                    equal(view.blockState(GATE),state(nativeRows,reconnect?"gate-open":"gate-closed"));
                    peer=new Peer(root,world,registry,players,storage,view,reconnect?921:920);
                    ready.complete(peer);
                    while(!stop.get()){
                        peer.spawn.tick();
                        peer.play.tick(System.nanoTime()/1_000_000);
                        for(Runnable task;(task=ops.poll())!=null;)task.run();
                        Thread.sleep(2);
                    }
                }catch(Exception failure){ready.completeExceptionally(failure);throw failure;}
                finally{
                    if(peer!=null){peer.play.shutdownOnCoordinator();peer.spawn.shutdownOnCoordinator();}
                }
                return null;
            });
            Throwable earlier=null;
            try{
                var peer=ready.get(8,TimeUnit.SECONDS);
                try(var client=new StockInventoryTcpTest.Client(listener,peers,peer,OTHER,expectedChunk,null)){
                    require(client.content.slots().get(41)==null&&client.content.slots().get(38).count()==1,
                            "the verified saved actor's ordinary paper/empty slots");
                    if(!reconnect){
                        client.wire.send(hex(nativeRows,"use-78"));
                        repairs(client,nativeRows,78,"blocked-off","blocked-air");
                        equal(peer.leverCount.get(),0);
                        client.wire.send(hex(nativeRows,"select-paper"));
                        client.wire.send(hex(nativeRows,"use-79"));
                        repairs(client,nativeRows,79,"lever-off","lever-air");
                        equal(peer.leverCount.get(),0);
                        client.wire.send(hex(nativeRows,"select-empty"));
                    }
                    int seq=reconnect?81:80;
                    String committed="edit-"+seq;
                    client.wire.send(hex(nativeRows,"use-"+seq));
                    bytes(client.wire.read(),hex(nativeRows,committed),"authoritative lever edit");
                    repairs(client,nativeRows,seq,committed,"lever-air");
                    equal(peer.leverCount.get(),1);
                    verify(nativeRows,seq,Objects.requireNonNull(peer.last));
                    if(!reconnect){
                        client.wire.send(hex(nativeRows,"use-82"));
                        bytes(client.wire.read(),hex(nativeRows,"gate-open"),"same owner opens the nearby saved gate");
                        repairs(client,nativeRows,82,"gate-open","gate-air");
                        equal(peer.gateCount.get(),1);
                    }
                    bytes(feed.read(CENTER).orElseThrow().encode(),expectedChunk,"nothing is published to saved chunks implicitly");
                    var plan=new CompletableFuture<SavedWorldWritePlan>();
                    ops.add(()->{
                        try{plan.complete(peer.lighting.prepareSave());}
                        catch(IOException failure){plan.completeExceptionally(failure);}
                    });
                    save(folder,plan.get(8,TimeUnit.SECONDS));
                    client.socket.shutdownOutput();
                    equal(client.result.get(8,TimeUnit.SECONDS).profile(),OWNER);
                    equal(peer.verified.get(),1);
                    peer.saved.get(8,TimeUnit.SECONDS);
                }
            }catch(Throwable failed){
                earlier=failed;throw failed;
            }finally{
                stop.set(true);
                try{owner.get(8,TimeUnit.SECONDS);}
                catch(Exception shutdown){if(earlier==null)throw shutdown;earlier.addSuppressed(shutdown);}
            }
        }
    }

    private static void repairs(StockInventoryTcpTest.Client c,Map<String,String> rows,int seq,String block,String neighbor)throws Exception{
        bytes(c.wire.read(),hex(rows,block),"actual clicked block correction for "+seq);
        bytes(c.wire.read(),hex(rows,neighbor),"actual neighbor correction for "+seq);
        bytes(c.wire.read(),hex(rows,"ack-"+seq),"actual click ACK "+seq);
    }

    private static void verify(Map<String,String> rows,int seq,SavedFloorLeverUse.Toggle effect){
        equal(effect.sound().name(),rows.get("sound-"+seq));
        equal(effect.actorlessEvent(),rows.get("event-"+seq));
        bytes(ByteBuffer.allocate(9).putFloat(effect.sound().volume()).putFloat(effect.sound().pitch())
                .put((byte)(effect.sound().includesActor()?1:0)).array(),hex(rows,"feedback-"+seq),"native click properties");
        equal(effect.noticeOrigins().size(),2);
        bytes(ByteBuffer.allocate(16).putLong(effect.noticeOrigins().get(0).pack()).putLong(effect.noticeOrigins().get(1).pack())
                .array(),hex(rows,"notice-"+seq),"native attachment notice origins");
    }

    private static final class Peer extends StockInventoryTcpTest.Peer{
        final SavedLightingWorld lighting;
        final AtomicInteger leverCount=new AtomicInteger(),gateCount=new AtomicInteger();
        volatile SavedFloorLeverUse.Toggle last;
        private SavedOakGateUse gate;
        private SavedFloorLeverUse lever;
        private int selected;
        Peer(Path root,SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles files,ExecutorService storage,
             SavedLightingWorld lighting,int entity){
            super(root,world,registry,files,storage,OWNER,entity);
            this.lighting=lighting;
        }
        @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            var boot=super.bootstrap(auth,joined);
            selected=joined.selectedSlot();
            gate=new SavedOakGateUse(lighting,auth.profile().id(),joined.entityId(),2,stockInventory(),selected,
                    Set.of(GATE),ignored->true,new Random(77));
            lever=new SavedFloorLeverUse(lighting,auth.profile().id(),2,Set.of(LEVER,BLOCKED),gate::held);
            return boot;
        }
        @Override int selectedForSave(){return selected;}
        @Override public BoundedPlayTranscript.Session open(Result auth)throws IOException{
            var held=new PlayHeldIngress(base.entity,effects->new PlayerHeldInput<>(new PlayerHeldInput.World<Stack>(){
                public int selectedSlot(){return selected;}
                public void selectSlot(int slot){require(gate.select(slot),"owner selected valid slot");selected=slot;}
                public void advanceHandEpoch(){}
                public Hand usedItemHand(){return Hand.MAIN;}
                public void stopUsing(){}
                public boolean clientLoaded(){return base.inventoryReady();}
                public void rememberInput(int flags){}
                public boolean sneaking(){return false;}
                public void setSneaking(boolean value){}
                public void acted(){}
                public void resetAttackStrength(){}
                public int entityId(){return base.entity;}
                public Stack markedHeld(Hand hand){return gate.held(hand);}
                public Tag animationComponent(Hand hand,String key){return null;}
                public void sendHeldSlot(int slot){effects.correctSelected(slot);}
                public void sendSwing(int actor,Hand hand,PlayerHeldInput.Animation animation,boolean self){effects.swing(actor,hand,animation,self);}
            }),id->List.of());
            return base.open(auth,inventoryRoute(),held,new PlayDigIngress(null,effects->use(auth,effects)));
        }
        private PlayerBlockUse<Stack,Void> use(Result auth,PlayDigIngress.Effects effects){
            return new PlayerBlockUse<>(new PlayerBlockUse.World<>(){
                public PlayerBlockUse.View player(){
                    var s=Objects.requireNonNull(base.latest.get(),"admitted owner movement view");
                    return new PlayerBlockUse.View(2,s.loaded(),s.position(),s.profile().body().pose(),s.profile().body().scale(),
                            4.5,s.profile().mode(),s.awaitingTeleport(),false,false);
                }
                public Stack held(Hand h){return gate.held(h);}
                public OptionalInt blockAt(int dim,calcite.game.BlockPos pos){
                    var at=BlockPos.unpack(pos.pack());
                    return dim==2&&at.chunk().equals(CENTER)&&at.y()>=0&&at.y()<256?
                            OptionalInt.of(lighting.blockState(at)):OptionalInt.empty();
                }
                public int minimumY(int dim){return 0;}
                public int maximumY(int dim){return 255;}
                public String itemId(Stack stack){return StockItemData.name(stack.item());}
                public Void preparePlacement(PlayerBlockUse.Interaction<Stack> click){return null;}
                public BlockResult useWithItem(PlayerBlockUse.Interaction<Stack> click,Void p,PlayerBlockUse.Effects<Stack> e){return BlockResult.EMPTY;}
                public BlockResult useWithoutItem(PlayerBlockUse.Interaction<Stack> click,Void p,PlayerBlockUse.Effects<Stack> e){
                    var at=BlockPos.unpack(click.hit().pos().pack());
                    if(at.equals(LEVER)||at.equals(BLOCKED)){
                        var effect=lever.use(auth.profile().id(),click,player());
                        if(effect.isEmpty())return BlockResult.REFUSED;
                        last=effect.get();
                        leverCount.incrementAndGet();
                        effects.edited(last.edit());
                        return BlockResult.DONE;
                    }
                    if(at.equals(GATE)){
                        var result=gate.use(auth.profile().id(),click,player(),base.latest.get().facing().yaw());
                        if(result.isEmpty())return BlockResult.REFUSED;
                        gateCount.incrementAndGet();
                        effects.edited(result.get().edit());
                        return BlockResult.DONE;
                    }
                    return BlockResult.REFUSED;
                }
                public boolean useItem(PlayerBlockUse.Interaction<Stack> click,Void p,PlayerBlockUse.Effects<Stack> e){return false;}
                public void sendBlockIn(int dim,calcite.game.BlockPos pos){blockAt(dim,pos).ifPresent(state->effects.correct(BlockPos.unpack(pos.pack()),state));}
                public void acknowledge(int seq){effects.acknowledge(seq);}
            });
        }
    }

    private static void seed(Path folder,Map<String,String> rows)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var file=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();
            var section=doc.section(3).orElseThrow();
            var floor=section.palette(RuntimePalette.Kind.BLOCK_STATES,registry).orElseThrow();
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            floor.set(15,15,15,1);
            for(var at:List.of(LEVER,GATE,BLOCKED)) floor.set(at.x()&15,15,at.z()&15,1);
            blocks.set(LEVER.x()&15,0,LEVER.z()&15,state(rows,"lever-off"));
            blocks.set(GATE.x()&15,0,GATE.z()&15,state(rows,"gate-closed"));
            blocks.set(BLOCKED.x()&15,0,BLOCKED.z()&15,state(rows,"blocked-off"));
            blocks.set(LAMP.x()&15,1,LAMP.z()&15,lamp());
            doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,floor))
                    .withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,blocks))
                    .writeTo(file,AnvilCompression.DEFLATE,84);
        }
    }
    private static void save(Path folder,SavedWorldWritePlan plan)throws IOException{
        var files=new HashMap<SavedWorldWritePlan.Region,AnvilRegionFile>();
        try{
            for(var chunk:plan.chunks()){
                var r=SavedWorldWritePlan.Region.containing(chunk);
                if(!files.containsKey(r))files.put(r,AnvilRegionFile.open(folder,r.x(),r.z(),false));
            }
            plan.writeTo(files,AnvilCompression.DEFLATE,85);
        }finally{for(var f:files.values())f.close();}
    }
    private static int lamp(){
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:redstone_lamp"));
    }
    private static int state(Map<String,String> rows,String label)throws Exception{
        return ((PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(hex(rows,label))).stateId();
    }
    private static byte[] hex(Map<String,String> rows,String label){return HexFormat.of().parseHex(Objects.requireNonNull(rows.get(label)));}
    private static Map<String,String> load(String source)throws Exception{
        var rows=new LinkedHashMap<String,String>();
        var stream=SavedFloorLeverTcpTest.class.getResourceAsStream("/calcite/world/saved-floor-lever-"+source+"-26.4.1.tsv");
        try(var read=new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream),StandardCharsets.UTF_8))){
            for(String line;(line=read.readLine())!=null;){
                if(line.startsWith("#"))continue;
                var pieces=line.split("\t",-1);
                require(pieces.length==2&&rows.putIfAbsent(pieces[0],pieces[1])==null,"unique lever witness row");
            }
        }
        equal(rows.size(),29);
        return rows;
    }
}
