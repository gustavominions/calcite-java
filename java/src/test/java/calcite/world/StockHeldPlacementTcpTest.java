package calcite.world;

import calcite.game.PlayerBlockUse;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput;
import calcite.runtime.PlayDigIngress;
import calcite.runtime.PlayHeldIngress;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.StockHeldPlacement;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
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

public final class StockHeldPlacementTcpTest {
    private static final LoginPackets.Profile PLAIN = new LoginPackets.Profile(new UUID(706, 1), "PlainStockOwner", List.of());
    private static final LoginPackets.Profile NAMED = new LoginPackets.Profile(new UUID(706, 2), "NamedStockOwner", List.of());
    private static final BlockPos SUPPORT = new BlockPos(-3, 63, -2);
    private static final BlockPos TARGET = new BlockPos(-3, 64, -2);
    private static final BlockPos LIT = new BlockPos(-4, 64, -2);
    private static final ChunkPos CENTER = SavedWorldTcpAdmissionTest.CENTER;
    private static final int SELECTED = 2;

    public static void main(String[] args) throws Exception {
        var vectors = load("native");
        var original = load("calcite");
        equal(List.copyOf(original.keySet()), List.copyOf(vectors.keySet()));
        for (var entry : vectors.entrySet()) bytes(original.get(entry.getKey()),entry.getValue(),"Calcite/official "+entry.getKey());
        String export = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (export == null) {
            System.out.println("Held placement fixtures matched; TCP skipped: verified registry export not supplied.");
            System.out.println("ok");
            return;
        }
        var root = Files.createTempDirectory("calcite-stock-held-placement");
        try { replay(root, PinnedVanillaRegistrySnapshot.load(Path.of(export)), vectors); }
        finally {
            try (var all = Files.walk(root)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("Held placement TCP: verified selected stock, two-peer authority, exact block/ACK, saved one-unit consumption.");
    }

    private static void replay(Path root, PinnedVanillaRegistrySnapshot reg, Map<String,byte[]> vectors) throws Exception {
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root);
        var folder = root.resolve("dimensions/fixture/deep/region");
        seedSupport(folder);
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(PLAIN.id(), player(inventory(vectors.get("stock-before")), "plain"));
        files.save(NAMED.id(), player(inventory(vectors.get("named")), "named"));
        var feed = SavedWorldTcpAdmissionTest.feed(root);
        byte[] original = feed.read(CENTER).orElseThrow().encode();
        try (var world = SavedWorldStart.open(root); var listener = new ServerSocket();
             var pool = Executors.newVirtualThreadPerTaskExecutor(); var disk = Executors.newSingleThreadExecutor();
             var ticks = Executors.newSingleThreadExecutor()) {
            var ready = new CompletableFuture<SavedLightingWorld>();
            var work = new LinkedBlockingQueue<Runnable>();
            var stop = new AtomicBoolean();
            var peers = new CopyOnWriteArrayList<Peer>();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(), "fixture listener not local");
            var owner = ticks.submit(() -> {
                try {
                    ready.complete(SavedLightingWorld.open(feed, CENTER).orElseThrow());
                    while (!stop.get()) {
                        long now = System.nanoTime() / 1_000_000;
                        for (var p : peers) { p.spawn.tick(); p.play.tick(now); }
                        for (Runnable task; (task = work.poll()) != null;) task.run();
                        Thread.sleep(2);
                    }
                } catch (Exception failure) {
                    ready.completeExceptionally(failure);
                    throw failure;
                } finally {
                    for (var p : peers) { p.play.shutdownOnCoordinator(); p.spawn.shutdownOnCoordinator(); }
                }
                return null;
            });
            Throwable failed = null;
            try {
                var lighting = ready.get(8, TimeUnit.SECONDS);
                var a = new Peer(root, world, reg, files, disk, PLAIN, 805, lighting);
                var b = new Peer(root, world, reg, files, disk, NAMED, 806, lighting);
                peers.add(a); peers.add(b);
                try (var c = new StockInventoryTcpTest.Client(listener, pool, a, NAMED.id(), original, null);
                     var d = new StockInventoryTcpTest.Client(listener, pool, b, PLAIN.id(), original, null)) {
                    equal(c.content.slots().get(38).count(), 2);
                    require(c.content.slots().get(38).patch().isEmpty() && !d.content.slots().get(38).patch().isEmpty(),
                            "both admitted owners load exactly their verified, different stock rows");
                    c.wire.send(vectors.get("invalid-selection"));
                    deny(c, vectors, 20, "empty");
                    equal(a.committed.get(), 0);
                    d.wire.send(vectors.get("select"));
                    deny(d, vectors, 21, "empty");
                    equal(b.committed.get(), 0);
                    c.wire.send(vectors.get("select"));
                    deny(c, vectors, 22, "empty");
                    c.wire.send(vectors.get("use-23"));
                    bytes(c.wire.read(), vectors.get("placed"), "accepted destination edit");
                    byte[] light = c.wire.read();
                    equal(ChunkPacket.LightUpdate.decode(light).position(), CENTER);
                    bytes(c.wire.read(), vectors.get("support"), "committed support restatement");
                    bytes(c.wire.read(), vectors.get("placed"), "committed destination restatement");
                    bytes(c.wire.read(), vectors.get("consumed-slot"), "only the actually selected slot was consumed");
                    bytes(c.wire.read(), vectors.get("ack-23"), "accepted placement sequence acknowledgement");
                    deny(c, vectors, 24, "placed");
                    d.wire.send(vectors.get("use-25"));
                    bytes(d.wire.read(), vectors.get("ack-25"), "far use acknowledges without repair or inventory/world change");
                    deny(d, vectors, 26, "placed");
                    equal(a.committed.get(), 1);
                    equal(b.committed.get(), 0);
                    equal(a.verified.get(), 1);
                    equal(b.verified.get(), 1);
                    bytes(feed.read(CENTER).orElseThrow().encode(), original, "placement doesn't implicitly save the Anvil source");

                    var plan = new CompletableFuture<SavedWorldWritePlan>();
                    work.add(() -> {
                        try {
                            equal(lighting.lightValue(false,LIT), 14);
                            plan.complete(lighting.prepareSave());
                        } catch (Throwable failure) { plan.completeExceptionally(failure); }
                    });
                    save(folder, plan.get(8, TimeUnit.SECONDS));
                    var reopening = SavedLightingWorld.open(feed,CENTER).orElseThrow();
                    equal(reopening.blockState(SUPPORT), 1);
                    equal(reopening.blockState(TARGET), state(vectors));
                    equal(reopening.lightValue(false,LIT), 14);
                    bytes(new ChunkPacket.LightUpdate(CENTER,reopening.snapshot(CENTER).orElseThrow().light()).encode(),light,
                            "placed light packet survives explicit saved-world reopen");

                    c.socket.shutdownOutput(); d.socket.shutdownOutput();
                    equal(c.result.get(8, TimeUnit.SECONDS).profile(), PLAIN);
                    equal(d.result.get(8, TimeUnit.SECONDS).profile(), NAMED);
                    a.saved.get(8, TimeUnit.SECONDS); b.saved.get(8, TimeUnit.SECONDS);
                }
                checkSaved(files, PLAIN.id(), vectors.get("stock-after"));
                checkSaved(files, NAMED.id(), vectors.get("named"));
            } catch (Throwable failure) {
                failed = failure;
                throw failure;
            } finally {
                stop.set(true);
                try { owner.get(8, TimeUnit.SECONDS); }
                catch (Exception stopping) {
                    if (failed == null) throw stopping;
                    failed.addSuppressed(stopping);
                }
            }
        }
    }

    private static int state(Map<String,byte[]> data) throws Exception {
        return ((calcite.wire.PlayBlockActionPackets.Update)calcite.wire.PlayBlockActionPackets.readResponse(data.get("placed"))).stateId();
    }

    private static CompoundTag inventory(byte[] nativeRow) throws IOException {
        return new CompoundTag(Map.of("Inventory",new ListTag(10,List.of((CompoundTag)NbtCodec.readNetwork(nativeRow)))));
    }

    private static void checkSaved(PlayerSaveFiles files, UUID owner, byte[] nativeRow) throws Exception {
        var saved = files.load(owner).orElseThrow().data();
        var list = (ListTag)saved.children().get("Inventory");
        equal(list.elements().size(), 1);
        bytes(NbtCodec.writeNetwork((CompoundTag)list.elements().getFirst()), nativeRow, "stock row exact after authority and GZIP reload");
        equal(saved.children().get("SelectedItemSlot"), new IntTag(SELECTED));
        equal(saved.children().get("playerGameType"), new IntTag(0));
    }

    private static void repair(StockInventoryTcpTest.Client c, Map<String,byte[]> vectors, int seq, String dest) throws Exception {
        bytes(c.wire.read(),vectors.get("support"), "support repair");
        bytes(c.wire.read(),vectors.get(dest), "destination repair");
        bytes(c.wire.read(),vectors.get("ack-"+seq), "sequence acknowledgement");
    }

    private static void deny(StockInventoryTcpTest.Client c, Map<String,byte[]> vectors, int seq, String dest) throws Exception {
        c.wire.send(vectors.get("use-"+seq));
        repair(c, vectors, seq, dest);
    }

    private static void seedSupport(Path dir) throws Exception {
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        try(var file = AnvilRegionFile.open(dir,CENTER.regionX(),CENTER.regionZ(),false)){
            var doc = ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();
            var section = doc.section(3).orElseThrow();
            var palette = section.palette(RuntimePalette.Kind.BLOCK_STATES, registry).orElseThrow();
            palette.set(SUPPORT.x()&15,SUPPORT.y()&15,SUPPORT.z()&15,1);
            doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,palette)).writeTo(file,AnvilCompression.DEFLATE,81);
        }
    }

    private static void save(Path folder, SavedWorldWritePlan plan) throws Exception {
        var handles = new HashMap<SavedWorldWritePlan.Region,AnvilRegionFile>();
        try {
            for (ChunkPos chunk : plan.chunks()) {
                var r = SavedWorldWritePlan.Region.containing(chunk);
                if (!handles.containsKey(r)) handles.put(r,AnvilRegionFile.open(folder,r.x(),r.z(),false));
            }
            plan.writeTo(handles,AnvilCompression.DEFLATE,82);
        } finally {
            for (var handle : handles.values()) handle.close();
        }
    }

    private static final class Peer extends StockInventoryTcpTest.Peer {
        final AtomicInteger committed = new AtomicInteger();
        private final SavedLightingWorld lighting;
        private StockHeldPlacement placement;
        Peer(Path root,SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles files,ExecutorService storage,
             LoginPackets.Profile profile,int entity,SavedLightingWorld lighting) {
            super(root,world,registry,files,storage,profile,entity);
            this.lighting=lighting;
        }
        @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result auth, PlayerPlacement.Join joined) throws IOException {
            var boot = super.bootstrap(auth,joined);
            placement = new StockHeldPlacement(stockInventory(),joined.selectedSlot(),lighting,(hit,to,shape)->to.equals(TARGET)
                    && BlockPos.unpack(hit.hit().pos().pack()).equals(SUPPORT));
            if (auth.profile().id().equals(PLAIN.id())) {
                require(placement.select(SELECTED),"scope hotbar acceptance");
                var initial = placement.held(Hand.MAIN);
                require(placement.supports(initial),"unmodified selected glowstone authorized");
                require(placement.select(3) && placement.select(SELECTED) && !placement.supports(initial),"slot cycle invalidates old lease");
                var replacement = placement.held(Hand.MAIN);
                stockInventory().setMenuSlot(38,replacement.stack());
                require(!placement.supports(replacement),"equal held replacement invalidates old lease");
                require(placement.select(joined.selectedSlot()),"restore verified initial selection");
            }
            return boot;
        }
        @Override int selectedForSave(){return placement.selected();}
        @Override public calcite.runtime.BoundedPlayTranscript.Session open(Result auth) throws IOException {
            var held = new PlayHeldIngress(base.entity,effects->new PlayerHeldInput<>(new PlayerHeldInput.World<StockHeldPlacement.Held>(){
                public int selectedSlot(){return placement.selected();}
                public void selectSlot(int slot){require(placement.select(slot),"held binding accepted an invalid slot");}
                public void advanceHandEpoch(){} // selected and same-stack replacement epochs live in the explicit owner adapter.
                public Hand usedItemHand(){return Hand.MAIN;}
                public void stopUsing(){}
                public boolean clientLoaded(){return base.inventoryReady();}
                public void rememberInput(int flags){}
                public boolean sneaking(){return false;}
                public void setSneaking(boolean ignored){}
                public void acted(){}
                public void resetAttackStrength(){}
                public int entityId(){return base.entity;}
                public StockHeldPlacement.Held markedHeld(Hand hand){return placement.held(hand);}
                public Tag animationComponent(Hand hand,String key){return null;}
                public void sendHeldSlot(int slot){effects.correctSelected(slot);}
                public void sendSwing(int id,Hand hand,PlayerHeldInput.Animation animation,boolean self){effects.swing(id,hand,animation,self);}
            }),ignored->List.of());
            return base.open(auth,inventoryRoute(),held,new PlayDigIngress(null,this::place));
        }
        private PlayerBlockUse<StockHeldPlacement.Held,Void> place(PlayDigIngress.Effects effects) {
            return new PlayerBlockUse<>(new PlayerBlockUse.World<>(){
                public PlayerBlockUse.View player(){
                    var snapshot = Objects.requireNonNull(base.latest.get(),"loaded owner snapshot");
                    return new PlayerBlockUse.View(2,snapshot.loaded(),snapshot.position(),snapshot.profile().body().pose(),
                            snapshot.profile().body().scale(),4.5,snapshot.profile().mode(),snapshot.awaitingTeleport(),false,false);
                }
                public StockHeldPlacement.Held held(Hand hand){return placement.held(hand);}
                public OptionalInt blockAt(int dim,calcite.game.BlockPos p){
                    var at=BlockPos.unpack(p.pack());
                    return dim==2&&at.chunk().equals(CENTER)&&at.y()>=0&&at.y()<256?
                            OptionalInt.of(lighting.blockState(at)):OptionalInt.empty();
                }
                public int minimumY(int dim){return 0;}
                public int maximumY(int dim){return 255;}
                public String itemId(StockHeldPlacement.Held stack){return StockItemData.name(stack.stack().item());}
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
                    committed.incrementAndGet();
                    effects.edited(edit.get());
                    return true;
                }
                public boolean blockItem(StockHeldPlacement.Held stack){return placement.supports(stack);}
                public void sendBlockIn(int dim,calcite.game.BlockPos p){blockAt(dim,p).ifPresent(state->effects.correct(BlockPos.unpack(p.pack()),state));}
                public void acknowledge(int sequence){effects.acknowledge(sequence);}
            });
        }
    }

    private static Map<String,byte[]> load(String source) throws Exception {
        var resource = StockHeldPlacementTcpTest.class.getResourceAsStream("/calcite/world/stock-held-placement-"+source+"-26.4.1.tsv");
        var rows = new LinkedHashMap<String,byte[]>();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(resource),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                if(line.startsWith("#"))continue;
                var f=line.split("\t",-1);
                require(f.length==2&&rows.putIfAbsent(f[0],HexFormat.of().parseHex(f[1]))==null,"unique official stock placement observation");
            }
        }
        equal(rows.size(),23);
        return rows;
    }
}
