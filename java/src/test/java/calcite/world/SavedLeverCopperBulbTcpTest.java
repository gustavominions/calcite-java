package calcite.world;

import calcite.game.PlayerBlockUse;
import calcite.game.PlayerBlockUse.BlockResult;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput;
import calcite.game.PlayerInventory;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.PlayDigIngress;
import calcite.runtime.PlayHeldIngress;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedLeverCopperBulbUse;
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

public final class SavedLeverCopperBulbTcpTest {
    private static final LoginPackets.Profile OWNER=new LoginPackets.Profile(new UUID(713,1),"CopperBulbOwner",List.of());
    private static final UUID OTHER=new UUID(713,2);
    private static final ChunkPos CENTER=SavedWorldTcpAdmissionTest.CENTER;
    private static final BlockPos LEVER=new BlockPos(-5,64,-3), BULB=new BlockPos(-4,64,-3),
            BLOCKED=new BlockPos(-2,64,-6), BLOCKED_BULB=new BlockPos(-1,64,-6), LAMP=new BlockPos(-1,65,-6);

    public static void main(String[] args)throws Exception{
        var official=load("native");
        equal(load("calcite"),official);
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){
            System.out.println("Saved copper-bulb witnesses matched; TCP skipped without verified local registry.");
            System.out.println("ok");
            return;
        }
        Path root=Files.createTempDirectory("saved-lever-copper-bulb");
        try{
            var pinned=PinnedVanillaRegistrySnapshot.load(Path.of(registry));
            var folder=root.resolve("dimensions/fixture/deep/region");
            SavedWorldStartTest.setUp(root);
            seed(folder,official);
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var paper=new CompoundTag(Map.of("id",new StringTag("minecraft:paper"),"count",new IntTag(1),"Slot",new ByteTag((byte)2)));
            var initial=new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(paper))));
            files.save(OWNER.id(),player(initial,"bulb-owner"));
            files.save(OTHER,player(new CompoundTag(Map.of()),"claimed-only"));
            var privateOther=root.resolve("players/data/"+OTHER+".dat");
            byte[] originalOther=Files.readAllBytes(privateOther);
            var firstLight=phase(root,pinned,files,official,false);
            var afterFirst=SavedLightingWorld.open(SavedWorldTcpAdmissionTest.feed(root),CENTER).orElseThrow();
            checkSaved(afterFirst,official,100,firstLight);
            var lastLight=phase(root,pinned,files,official,true);
            var afterSecond=SavedLightingWorld.open(SavedWorldTcpAdmissionTest.feed(root),CENTER).orElseThrow();
            checkSaved(afterSecond,official,102,lastLight);
            equal(afterSecond.blockState(BLOCKED),state(official,"blocked-off"));
            equal(afterSecond.blockState(BLOCKED_BULB),state(official,"bulb-off"));
            equal(afterSecond.blockState(LAMP),lamp());
            var ownerAfter=files.load(OWNER.id()).orElseThrow().data();
            equal(ownerAfter.children().get("Inventory"),initial.children().get("Inventory"));
            equal(ownerAfter.children().get("SelectedItemSlot"),new IntTag(5));
            equal(ownerAfter.children().get("FixtureOwner"),new StringTag("bulb-owner"));
            bytes(Files.readAllBytes(privateOther),originalOther,"claimed UUID's save remained untouched");
        }finally{
            try(var all=Files.walk(root)){
                for(var path:all.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("Saved copper bulb TCP: two verified logins, exact rising/falling blocks and lights, explicit Anvil persistence.");
    }

    private static void checkSaved(SavedLightingWorld world,Map<String,String> rows,int seq,byte[] sentLight)throws Exception{
        equal(world.blockState(LEVER),state(rows,"lever-"+seq));
        equal(world.blockState(BULB),state(rows,"bulb-"+seq));
        int light=Integer.parseInt(rows.get("emission-"+seq));
        equal(world.lightValue(false,BULB),light);
        equal(world.lightValue(false,new BlockPos(BULB.x(),BULB.y()+1,BULB.z())),Math.max(0,light-1));
        bytes(new ChunkPacket.LightUpdate(CENTER,world.snapshot(CENTER).orElseThrow().light()).encode(),sentLight,
                "reopened actual Anvil light layers match the received published light packet");
    }

    private static byte[] phase(Path root,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles players,
                              Map<String,String> nativeRows,boolean reconnect)throws Exception{
        Path folder=root.resolve("dimensions/fixture/deep/region");
        var feed=SavedWorldTcpAdmissionTest.feed(root);
        byte[] expectedChunk=feed.read(CENTER).orElseThrow().encode();
        try(var world=SavedWorldStart.open(root);var listener=new ServerSocket();
            var peers=Executors.newVirtualThreadPerTaskExecutor();var storage=Executors.newSingleThreadExecutor();
            var coordinator=Executors.newSingleThreadExecutor()){
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(),"authored-only copper bulb socket");
            var stop=new AtomicBoolean();
            var ready=new CompletableFuture<Peer>();
            var ops=new LinkedBlockingQueue<Runnable>();
            var owner=coordinator.submit(()->{
                Peer peer=null;
                try{
                    var view=SavedLightingWorld.open(feed,CENTER).orElseThrow();
                    var previousLever=state(nativeRows,reconnect?"lever-100":"lever-off");
                    var previousBulb=state(nativeRows,reconnect?"bulb-100":"bulb-off");
                    equal(view.blockState(LEVER),previousLever);
                    equal(view.blockState(BULB),previousBulb);
                    var a=new SavedLightingWorld.Replacement(LEVER,previousLever,state(nativeRows,reconnect?"lever-101":"lever-100"));
                    var stale=new SavedLightingWorld.Replacement(BULB,previousBulb+99,previousBulb);
                    var out=new SavedLightingWorld.Replacement(new BlockPos(0,64,-3),0,1);
                    require(view.replaceCoupled(a,stale).isEmpty()&&view.replaceCoupled(a,out).isEmpty(),
                            "neither stale nor out-of-center second operand can edit the first");
                    equal(view.blockState(LEVER),previousLever);
                    equal(view.blockState(BULB),previousBulb);
                    require(view.prepareSave().chunks().isEmpty(),"refused preflights do not mark dirty sections");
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
                    byte[] light;
                    if(!reconnect){
                        client.wire.send(hex(nativeRows,"use-98"));
                        repairs(client,nativeRows,98,"blocked-off","blocked-air");
                        equal(peer.count.get(),0);
                        equal(peer.blocked.get(),1);
                        client.wire.send(hex(nativeRows,"select-paper"));
                        client.wire.send(hex(nativeRows,"use-99"));
                        repairs(client,nativeRows,99,"lever-off","lever-air");
                        equal(peer.count.get(),0);
                        client.wire.send(hex(nativeRows,"select-empty"));
                        light=click(client,peer,nativeRows,100,1,true);
                    }else{
                        click(client,peer,nativeRows,101,1,false);
                        light=click(client,peer,nativeRows,102,2,true);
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
                    return Objects.requireNonNull(light);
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

    private static byte[] click(StockInventoryTcpTest.Client client,Peer peer,Map<String,String> rows,
                                int seq,int count,boolean lightChanged)throws Exception{
        client.wire.send(hex(rows,"use-"+seq));
        bytes(client.wire.read(),hex(rows,"lever-"+seq),"authoritative lever written first");
        bytes(client.wire.read(),hex(rows,"bulb-"+seq),"authoritative bulb follows immediately");
        byte[] light=null;
        if(lightChanged){
            light=client.wire.read();
            equal(ChunkPacket.LightUpdate.decode(light).position(),CENTER);
        }
        repairs(client,rows,seq,"lever-"+seq,"lever-air");
        equal(peer.count.get(),count);
        var effect=Objects.requireNonNull(peer.last);
        equal(effect.leverSound().name(),rows.get("sound-"+seq));
        equal(effect.leverSound().position(),LEVER);
        equal(effect.leverEvent(),rows.get("event-"+seq));
        bytes(ByteBuffer.allocate(9).putFloat(effect.leverSound().volume()).putFloat(effect.leverSound().pitch())
                .put((byte)1).array(),hex(rows,"feedback-"+seq),"native lever click");
        var target=rows.get("bulb-sound-"+seq);
        if(target.equals("-"))require(effect.bulbSound().isEmpty(),"falling edge is silent at the bulb");
        else equal(effect.bulbSound().orElseThrow(),new SavedLeverCopperBulbUse.Sound(target,BULB,1,1));
        bytes(ByteBuffer.allocate(16).putLong(effect.leverNoticeOrigins().get(0).pack())
                .putLong(effect.leverNoticeOrigins().get(1).pack()).array(),hex(rows,"notice-"+seq),"native attachment notices");
        equal(peer.emission.get(),Integer.parseInt(rows.get("emission-"+seq)));
        return light;
    }

    private static final class Peer extends StockInventoryTcpTest.Peer{
        final SavedLightingWorld lighting;
        final AtomicInteger count=new AtomicInteger(),blocked=new AtomicInteger(),emission=new AtomicInteger();
        volatile SavedLeverCopperBulbUse.Toggle last;
        private SavedLeverCopperBulbUse pair;
        private int selected;
        Peer(Path root,SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles files,ExecutorService storage,
             SavedLightingWorld lighting,int entity){
            super(root,world,registry,files,storage,OWNER,entity);
            this.lighting=lighting;
        }
        @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            var boot=super.bootstrap(auth,joined);
            selected=joined.selectedSlot();
            pair=new SavedLeverCopperBulbUse(lighting,auth.profile().id(),2,Set.of(LEVER,BLOCKED),this::held,
                    p->p.equals(LEVER)||p.equals(BULB)||p.equals(BLOCKED)||p.equals(BLOCKED_BULB));
            return boot;
        }
        private Stack held(Hand hand){return hand==Hand.MAIN?stockInventory().selected(selected):stockInventory().worn(PlayerInventory.Equipment.OFFHAND);}
        @Override int selectedForSave(){return selected;}
        @Override public BoundedPlayTranscript.Session open(Result auth)throws IOException{
            var held=new PlayHeldIngress(base.entity,effects->new PlayerHeldInput<>(new PlayerHeldInput.World<Stack>(){
                public int selectedSlot(){return selected;}
                public void selectSlot(int slot){require(slot>=0&&slot<=8,"owner selected valid slot");selected=slot;}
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
                public Stack markedHeld(Hand hand){return held(hand);}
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
                public Stack held(Hand h){return Peer.this.held(h);}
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
                        if(at.equals(BLOCKED))blocked.incrementAndGet();
                        // The client claims another identity on login; the world only sees the verified principal.
                        require(pair.use(OTHER,click,player()).isEmpty(),"claimed account cannot act");
                        if(at.equals(LEVER) && held(Hand.MAIN)==null){
                            var denied=new SavedLeverCopperBulbUse(lighting,auth.profile().id(),2,Set.of(LEVER),Peer.this::held,
                                    p2->p2.equals(LEVER));
                            require(denied.use(auth.profile().id(),click,player()).isEmpty(),"no rights at receiver, no lever change");
                            equal(lighting.blockState(LEVER),click.state());
                        }
                        var effect=pair.use(auth.profile().id(),click,player());
                        if(effect.isEmpty())return BlockResult.REFUSED;
                        last=effect.get();
                        count.incrementAndGet();
                        emission.set(lighting.lightValue(false,BULB));
                        last.edits().forEach(effects::edited);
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
            for(var at:List.of(LEVER,BLOCKED)) floor.set(at.x()&15,15,at.z()&15,1);
            blocks.set(LEVER.x()&15,0,LEVER.z()&15,state(rows,"lever-off"));
            for(var p:List.of(BULB,BLOCKED_BULB))blocks.set(p.x()&15,0,p.z()&15,state(rows,"bulb-off"));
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
        var stream=SavedLeverCopperBulbTcpTest.class.getResourceAsStream("/calcite/world/saved-lever-copper-bulb-"+source+"-26.4.1.tsv");
        try(var read=new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream),StandardCharsets.UTF_8))){
            for(String line;(line=read.readLine())!=null;){
                if(line.startsWith("#"))continue;
                var pieces=line.split("\t",-1);
                require(pieces.length==2&&rows.putIfAbsent(pieces[0],pieces[1])==null,"unique copper bulb witness row");
            }
        }
        equal(rows.size(),41);
        return rows;
    }
}
