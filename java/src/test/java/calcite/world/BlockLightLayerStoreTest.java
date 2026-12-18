package calcite.world;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import calcite.world.LightSectionTopology.Section;

public final class BlockLightLayerStoreTest {
    private static final String GOLDEN = "a4fd28877ceb945339ed956a2ded95b3a00a1699e6507e8a8060e9af0db400c4";
    private final MessageDigest digest = MessageDigest.getInstance("SHA-256");
    private final ByteBuffer word = ByteBuffer.allocate(8);
    private final boolean official;
    private BlockLightLayerStore layers;
    private Vanilla vanilla;
    private int operations, publications, observed;

    private BlockLightLayerStoreTest(boolean official) throws Exception {
        this.official = official;
        fresh();
    }

    public static void main(String[] args) throws Exception {
        new BlockLightLayerStoreTest(args.length == 1 && args[0].equals("--official")).run();
    }

    private void run() throws Exception {
        Section p = new Section(0, -4, 0), side = new Section(-1, -5, -1);
        BlockPos corner = new BlockPos(0, -64, 0), center = new BlockPos(7, -60, 8);
        queue(p, 2, "zero");
        require(layers.visibleLayer(p).isEmpty() && !layers.dataForPacket(p).orElseThrow().isEmpty(),
                "unpublished explicit zero is preferred for packet");
        status(p, false);
        put(corner, 14); // updates the shared queued layer at initial creation
        require(layers.dataForPacket(p).orElseThrow().get(0, 0, 0) == 14, "initial shared pending data");
        publish();
        require(layers.visibleLayer(p).orElseThrow().get(0, 0, 0) == 14 && layers.queuedLayer(p).isEmpty(),
                "queue installed and consumed");
        var firstVisible = layers.visibleLayer(p).orElseThrow();
        put(corner, 4); // must copy the already visible layer
        put(center, 9);
        require(layers.visibleLevel(corner) == 14 && firstVisible.get(0, 0, 0) == 14,
                "copy-on-write before publish");
        queue(p, 1, "12");
        require(layers.dataForPacket(p).orElseThrow().get(0, 0, 0) == 12 && layers.visibleLevel(corner) == 14,
                "queued takes packet priority but not visible levels");
        retain(new ChunkPos(0, 0), true);
        status(p, true);
        publish();
        require(layers.visibleLayer(p).isEmpty() && layers.queuedLayer(p).orElseThrow().get(0, 0, 0) == 12,
                "queued replacement retained ahead of removed stored bytes");
        require(layers.queuedLayer(side).isEmpty(), "retention is scoped to its column");
        retain(new ChunkPos(0, 0), false);
        require(layers.queuedLayer(p).isPresent(), "turning retention off leaves queued layer");
        queue(side, 1, "0");
        require(layers.dataForPacket(side).orElseThrow().isEmpty(), "uniform no bytes zero is empty");
        status(p, false);
        queue(side, 0, "0"); // cancellation before publish doesn't destroy the already allocated layer
        publish();
        require(layers.visibleLevel(corner) == 12 && layers.visibleLayer(side).orElseThrow().isEmpty(), "reload from retained light");
        status(p, true);
        status(p, false); // no cleanup occurs for cancelled removal
        publish();
        require(layers.visibleLevel(corner) == 12, "cancelled removal preserves light");
        status(p, true);
        publish();
        require(layers.queuedLayer(p).isEmpty(), "non-retained removal discards layer");

        try (var stream = getClass().getResourceAsStream("block-light-layers-26.4.1.tsv");
             var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            for (String line; (line=reader.readLine()) != null;) {
                String[] f = line.split("\t");
                switch (f[0]) {
                    case "case" -> fresh();
                    case "status" -> status(section(f), n(f[4]) != 0);
                    case "retain" -> retain(new ChunkPos(n(f[1]), n(f[2])), n(f[3]) != 0);
                    case "queue" -> queue(section(f), n(f[4]), f[5]);
                    case "run" -> publish();
                    case "layer" -> observe(section(f));
                    default -> throw new AssertionError(line);
                }
            }
        }

        String hash = HexFormat.of().formatHex(digest.digest());
        require(GOLDEN.equals(hash) && operations == 1617 && publications == 601 && observed == 11112,
                "pinned saved-layer golden mismatch: " + hash);
        System.out.println("Saved block light layers " + (official ? "official Mojang matches" : "Java standalone")
                + ": operations=" + operations + ", publications=" + publications + ", layer observations="
                + observed + ", SHA-256=" + hash);
    }

    private void fresh() throws Exception {
        layers = new BlockLightLayerStore();
        vanilla = official ? new Vanilla() : null;
        observeState();
    }

    private void status(Section section, boolean empty) throws Exception {
        layers.updateSectionStatus(section,empty);
        if (official) vanilla.status(section,empty);
        operations++;
        observeState();
        observe(section);
    }

    private void retain(ChunkPos chunk, boolean retain) throws Exception {
        layers.retainData(chunk, retain);
        if (official) vanilla.retain(chunk, retain);
        operations++;
        observeState();
    }

    private void queue(Section section, int mode, String value) throws Exception {
        byte[] explicit = null;
        int fill = 0;
        if (mode == 1) fill = n(value);
        else if (mode == 2) {
            explicit = new byte[2048];
            if (!value.equals("zero")) {
                long seed = Long.parseLong(value);
                for (int i = 0; i < 2048; i++) {
                    seed = seed * 6364136223846793005L + 1442695040888963407L;
                    explicit[i] = (byte) (seed >>> 33);
                }
            }
        }
        layers.queueSectionData(section, mode == 0 ? null : mode == 1 ? new NibbleLayer(fill) : NibbleLayer.fromBytes(explicit));
        if (official) vanilla.queue(section, mode, fill, explicit);
        operations++;
        observeState();
        observe(section);
    }

    private void put(BlockPos position, int level) throws Exception {
        layers.setStoredLevel(position, level);
        if (official) vanilla.put(position,level);
        operations++;
        observeState();
        observe(new Section(position.x() >> 4, position.y() >> 4, position.z() >> 4));
    }

    private void publish() throws Exception {
        var change = layers.publish();
        if (official) {
            var expected = vanilla.publish();
            require(change.equals(expected), "published removal, change, visible and callback sets differ");
        }
        publications++;
        putLong(2);
        set(change.removed()); set(change.changed()); set(change.visible()); set(change.notificationTargets());
        observeState();
    }

    private void observeState() throws Exception {
        var queued = layers.queuedSections();
        var updating = layers.updatingSections();
        var visible = layers.visibleSections();
        boolean work = layers.hasInconsistencies();
        if (official) {
            require(queued.equals(vanilla.keys(vanilla.queued.get(vanilla.store))), "queued section keys");
            require(updating.equals(vanilla.layerKeys(vanilla.updating)), "updating section keys");
            require(visible.equals(vanilla.layerKeys(vanilla.visible)), "visible section keys");
            require(work == vanilla.work.getBoolean(vanilla.store), "native inconsistency bit");
        }
        putLong(0); putLong(work ? 1 : 0); set(queued); set(updating); set(visible);
    }

    private void observe(Section section) throws Exception {
        putLong(1);
        putLong(section.packed());
        observe(layers.queuedLayer(section), official ? vanilla.lookup(vanilla.queued.get(vanilla.store),section) : null);
        observe(layers.updatingLayer(section), official ? vanilla.lookupLayer(vanilla.updating,section) : null);
        observe(layers.visibleLayer(section), official ? vanilla.lookupLayer(vanilla.visible,section) : null);
        observe(layers.dataForPacket(section), official ? vanilla.packet.invoke(vanilla.store,section.packed()) : null);
        observed += 4;
    }

    private void observe(Optional<NibbleLayer> own, Object nativeLayer) throws Exception {
        if (official) require(own.isPresent() == (nativeLayer != null), "layer presence");
        if (own.isEmpty()) { digest.update((byte)0); return; }
        var layer = own.orElseThrow();
        boolean empty = layer.isEmpty();
        if (official) require(empty == (boolean) vanilla.empty.invoke(nativeLayer), "layer distinguishes uniform from explicit zero");
        digest.update((byte)(empty ? 1 : 2));
        if (empty) return;
        byte[] data = layer.toBytes();
        if (official) require(Arrays.equals(data,(byte[]) vanilla.data.invoke(vanilla.copy.invoke(nativeLayer))), "layer bytes");
        digest.update(data);
    }

    private void set(Set<Section> sections) {
        putLong(sections.size());
        sections.stream().mapToLong(Section::packed).sorted().forEach(this::putLong);
    }
    private void putLong(long value) { word.clear(); word.putLong(value); digest.update(word.array()); }
    private static int n(String s) { return Integer.parseInt(s); }
    private static Section section(String[] f) { return new Section(n(f[1]), n(f[2]), n(f[3])); }
    private static void require(boolean condition,String message) { if(!condition) throw new AssertionError(message); }

    private static final class Vanilla {
        final Object engine, store;
        final Field queued, updating, visible, changed, removal, work, underlyingMap;
        final Method status, retention, schedule, set, packet, empty, data, copy, reconcile, swap, lookup;
        final Constructor<?> fill, explicit;
        final Set<Section> notifications = new HashSet<>();

        Vanilla() throws Exception {
            Class<?> getter = Class.forName("net.minecraft.world.level.chunk.LightChunkGetter");
            Class<?> block = Class.forName("net.minecraft.world.level.lighting.BlockLightEngine");
            Class<?> lightEngine = Class.forName("net.minecraft.world.level.lighting.LightEngine");
            Class<?> state = Class.forName("net.minecraft.world.level.lighting.LayerLightSectionStorage");
            Class<?> layer = Class.forName("net.minecraft.world.level.chunk.DataLayer");
            Class<?> layerMap = Class.forName("net.minecraft.world.level.lighting.DataLayerStorageMap");
            Class<?> section = Class.forName("net.minecraft.core.SectionPos");
            Class<?> longMap = Class.forName("it.unimi.dsi.fastutil.longs.Long2ObjectMap");
            Method packed = section.getMethod("asLong");
            var proxy = Proxy.newProxyInstance(getter.getClassLoader(),new Class<?>[]{getter},(p,m,a)-> {
                if (m.getName().equals("onLightUpdate")) {
                    notifications.add(Section.unpack((long)packed.invoke(a[1])));
                    return null;
                }
                throw new UnsupportedOperationException(m.getName());
            });
            engine = block.getConstructor(getter).newInstance(proxy);
            store = field(lightEngine,"storage").get(engine);
            queued = field(state,"queuedSections"); updating = field(state,"updatingSectionData");
            visible = field(state,"visibleSectionData"); changed = field(state,"changedSections");
            removal = field(state,"toRemove"); work = field(state,"hasInconsistencies");
            underlyingMap = field(layerMap,"map");
            status = accessible(state,"updateSectionStatus",long.class,boolean.class);
            retention = accessible(state,"retainData",long.class,boolean.class);
            schedule = accessible(state,"queueSectionData",long.class,layer);
            set = accessible(state,"setStoredLevel",long.class,int.class);
            packet = accessible(state,"getDataLayerData",long.class);
            reconcile = accessible(state,"markNewInconsistencies",lightEngine);
            swap = accessible(state,"swapSectionMap");
            lookup = longMap.getMethod("get",long.class);
            empty = layer.getMethod("isEmpty");
            data = layer.getMethod("getData");
            copy = layer.getMethod("copy");
            fill = layer.getConstructor(int.class);
            explicit = layer.getConstructor(byte[].class);
        }

        void status(Section section, boolean empty) throws Exception { status.invoke(store,section.packed(),empty); }
        void retain(ChunkPos chunk, boolean retain) throws Exception { retention.invoke(store,new Section(chunk.x(),0,chunk.z()).packed(),retain); }
        void put(BlockPos position,int level) throws Exception { set.invoke(store,position.pack(),level); }
        void queue(Section section, int mode, int value, byte[] bytes) throws Exception {
            Object layer = mode == 0 ? null : mode == 1 ? fill.newInstance(value) : explicit.newInstance((Object)bytes.clone());
            schedule.invoke(store,section.packed(),layer);
        }
        BlockLightLayerStore.Publication publish() throws Exception {
            Set<Section> removed = setOf((Set<?>) removal.get(store));
            reconcile.invoke(store,engine);
            Set<Section> dirty = setOf((Set<?>) changed.get(store));
            notifications.clear();
            swap.invoke(store);
            return new BlockLightLayerStore.Publication(removed,dirty,notifications,layerKeys(visible));
        }
        Object lookupLayer(Field map, Section section) throws Exception { return lookup(underlyingMap.get(map.get(store)),section); }
        Object lookup(Object map, Section section) throws Exception { return lookup.invoke(map,section.packed()); }
        Set<Section> layerKeys(Field map) throws Exception { return keys(underlyingMap.get(map.get(store))); }
        Set<Section> keys(Object data) { return setOf(((Map<?,?>)data).keySet()); }
        private static Set<Section> setOf(Set<?> raw) {
            Set<Section> result = new HashSet<>();
            for(Object r:raw) result.add(Section.unpack((Long)r));
            return result;
        }
        private static Field field(Class<?> owner,String name) throws Exception {
            var field = owner.getDeclaredField(name); field.setAccessible(true); return field;
        }
        private static Method accessible(Class<?> owner,String name,Class<?>... types) throws Exception {
            var method = owner.getDeclaredMethod(name,types); method.setAccessible(true); return method;
        }
    }
}
