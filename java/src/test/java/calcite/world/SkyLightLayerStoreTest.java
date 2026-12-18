package calcite.world;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;

import calcite.world.LightSectionTopology.Section;

public final class SkyLightLayerStoreTest {
    private static final String GOLDEN = "1c273a8833502be55fdbdf2851720bcfe97fc874e72f29584b7c8ad2c3e9852b";
    private final MessageDigest digest = MessageDigest.getInstance("SHA-256");
    private final ByteBuffer word = ByteBuffer.allocate(8);
    private final boolean official;
    private SkyLightLayerStore layers;
    private Vanilla vanilla;
    private int operations, publications, observed, levels, markers;

    private SkyLightLayerStoreTest(boolean official) throws Exception {
        this.official = official;
        fresh();
    }

    public static void main(String[] args) throws Exception {
        new SkyLightLayerStoreTest(args.length == 1 && args[0].equals("--official")).run();
    }

    private void run() throws Exception {
        ChunkPos column = new ChunkPos(-1, 2);
        Section upper = new Section(-1, 5, 2), lower = new Section(-1, -2, 2);
        BlockPos min = local(upper, 3, 0, 9), above = local(upper.offset(0, 3, 0), 3, 9, 9);
        BlockPos inGap = local(new Section(-1, 2, 2), 3, 9, 9);
        BlockPos atBottom = local(lower, 3, 11, 9);
        require(layers.bottomSectionY() == Integer.MAX_VALUE, "empty historical floor");
        level(above);
        require(layers.visibleLevel(above) == 15 && layers.updatingLevel(above) == 0, "unlit missing column");
        enabled(column, true);
        require(layers.updatingLevel(above) == 15, "enabled missing column");
        queue(upper, 2, "17");
        status(upper, false);
        require(layers.bottomSectionY() == 4 && layers.topSectionY(column) == 7, "top is exclusive");
        put(min, 4);
        level(inGap);
        require(layers.updatingLevel(inGap) == layers.updatingLevel(new BlockPos(min.x(), min.y()-16, min.z())),
                "an empty vertical gap inherits the next section's bottom voxel");
        publish();
        observe(upper);
        require(layers.visibleLevel(inGap) == layers.updatingLevel(inGap), "pinned visible sky after swap");
        status(lower, false);
        require(layers.updatingLevel(atBottom) == layers.visibleLevel(inGap), "new lower layer repeats upper bottom plane");
        for (int y=0; y<16; y++) level(local(lower, 3, y, 9));
        BlockPos lowerEdge = local(lower, 9, 15, 8);
        level(lowerEdge);
        fill(lower, 7);
        require(layers.updatingLevel(atBottom) == 7, "bulk fill replaces updating layer");
        publish();
        status(upper, true);
        require(layers.topSectionY(column) == 7, "top pending removal held until publish");
        publish();
        require(layers.topSectionY(column) == 0 && layers.bottomSectionY() == -3, "top follows retained lower section");
        require(layers.visibleLevel(inGap) == 15 && layers.visibleLevel(atBottom) == 7, "upper gap becomes full sky");
        enabled(column, false);
        require(layers.updatingLevel(inGap) == 0 && layers.visibleLevel(inGap) == 15, "enabled state only gates updating default");
        retain(column, true);
        status(lower, true);
        publish();
        require(layers.topSectionY(column) == -3 && !layers.hasDataAtOrBelow(-4), "unload keeps historical floor");
        observe(lower); level(atBottom);
        require(layers.dataForPacket(lower).orElseThrow().get(3, 4, 9) == 7, "removed bytes retained by column");

        for (long seed : new long[]{0, 123, -23045891300177L, 0x221431abf3L}) {
            fresh();
            SplittableRandom rnd = new SplittableRandom(seed);
            for (int i = 0; i < 420; i++) {
                Section sec = new Section(rnd.nextInt(-2, 3), rnd.nextInt(-7, 11), rnd.nextInt(-2, 3));
                ChunkPos c = new ChunkPos(sec.x(), sec.z());
                int op = rnd.nextInt(20);
                switch (op) {
                    case 0, 1, 2, 3 -> status(sec, rnd.nextBoolean());
                    case 4, 5 -> enabled(c, rnd.nextBoolean());
                    case 6 -> retain(c, rnd.nextBoolean());
                    case 7 -> queue(sec, 0, "0");
                    case 8 -> queue(sec, 1, Integer.toString(rnd.nextInt(16)));
                    case 9 -> queue(sec, 2, "zero");
                    case 10 -> queue(sec, 2, Long.toString(rnd.nextLong()));
                    case 11, 12, 13 -> publish();
                    case 14, 15, 16 -> {
                        if (layers.stores(sec)) put(local(sec,rnd.nextInt(16),rnd.nextInt(16),rnd.nextInt(16)),rnd.nextInt(16));
                        else observe(sec);
                    }
                    case 17 -> {
                        if (layers.stores(sec)) fill(sec, rnd.nextInt(16));
                        else status(sec, false);
                    }
                    case 18, 19 -> observe(sec);
                    default -> throw new AssertionError(op);
                }
                mark(sec);
                level(local(sec,rnd.nextInt(16),rnd.nextInt(16),rnd.nextInt(16)));
                level(local(sec.offset(0, rnd.nextInt(-16, 18), 0),rnd.nextInt(16),rnd.nextInt(16),rnd.nextInt(16)));
            }
            publish();
        }

        String hash = HexFormat.of().formatHex(digest.digest());
        require(GOLDEN.equals(hash) && operations == 1191 && publications == 243 && observed == 4756
                && markers == 1859 && levels == 3380, "pinned sky-layer golden mismatch: " + hash);
        System.out.println("Saved sky light layers " + (official ? "official Mojang matches" : "Java standalone")
                + ": operations=" + operations + ", publications=" + publications + ", layer observations="
                + observed + ", top markers=" + markers + ", level pairs=" + levels + ", SHA-256=" + hash);
    }

    private void fresh() throws Exception {
        layers = new SkyLightLayerStore();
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

    private void fill(Section section, int value) throws Exception {
        layers.fillStoredLayer(section,value);
        if (official) vanilla.fill(section,value);
        operations++;
        observe(section);
    }

    private void enabled(ChunkPos column, boolean lightOn) throws Exception {
        layers.setLightEnabled(column,lightOn);
        if (official) vanilla.enabled(column,lightOn);
        operations++;
        mark(new Section(column.x(), 0, column.z()));
    }

    private void level(BlockPos pos) throws Exception {
        int updating = layers.updatingLevel(pos), visible = layers.visibleLevel(pos);
        if (official) {
            int nUpdating = (int)vanilla.level.invoke(vanilla.store,pos.pack(),true);
            int nVisible = (int)vanilla.level.invoke(vanilla.store,pos.pack(),false);
            require(updating == nUpdating && visible == nVisible, "light at " + pos + ": " + updating + "," + visible
                    + " vs " + nUpdating + "," + nVisible);
        }
        putLong(3); putLong(pos.pack()); putLong(updating); putLong(visible);
        levels++;
    }

    private void mark(Section sec) throws Exception {
        var column = new ChunkPos(sec.x(),sec.z());
        int floor = layers.bottomSectionY(), ceiling = layers.topSectionY(column);
        boolean below = layers.hasDataAtOrBelow(sec.y()), above = layers.aboveData(sec), lit = layers.lightEnabled(column);
        if (official) {
            require(floor == (int)vanilla.bottom.invoke(vanilla.store), "lowest");
            require(ceiling == (int)vanilla.top.invoke(vanilla.store,new Section(sec.x(),0,sec.z()).packed()), "column top");
            require(below == (boolean)vanilla.hasBelow.invoke(vanilla.store,sec.y()), "hasDataAtOrBelow");
            require(above == (boolean)vanilla.above.invoke(vanilla.store,sec.packed()), "aboveData");
            require(lit == (boolean)vanilla.enabledAt.invoke(vanilla.store,sec.packed()), "enabled");
        }
        putLong(4); putLong(sec.packed()); putLong(floor); putLong(ceiling);
        putLong((below ? 1 : 0) + (above ? 2 : 0) + (lit ? 4 : 0));
        markers++;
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
    private static BlockPos local(Section s, int x, int y, int z) { return new BlockPos(s.x()*16+x, s.y()*16+y, s.z()*16+z); }
    private static void require(boolean condition,String message) { if(!condition) throw new AssertionError(message); }

    private static final class Vanilla {
        final Object store;
        final Field queued, updating, visible, changed, removal, work, underlyingMap;
        final Method status, retention, schedule, set, packet, empty, data, copy, reconcile, swap, lookup;
        final Method top, bottom, above, hasBelow, level, enable, enabledAt, writable, fillAll;
        final Constructor<?> fill, explicit;
        final Set<Section> notifications = new HashSet<>();

        Vanilla() throws Exception {
            Class<?> getter = Class.forName("net.minecraft.world.level.chunk.LightChunkGetter");
            Class<?> sky = Class.forName("net.minecraft.world.level.lighting.SkyLightSectionStorage");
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
            Constructor<?> constructor = sky.getDeclaredConstructor(getter);
            constructor.setAccessible(true);
            store = constructor.newInstance(proxy);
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
            top = accessible(sky,"getTopSectionY",long.class);
            bottom = accessible(sky,"getBottomSectionY");
            above = accessible(sky,"isAboveData",long.class);
            hasBelow = accessible(sky,"hasLightDataAtOrBelow",int.class);
            level = accessible(sky,"getLightValue",long.class,boolean.class);
            enable = accessible(state,"setLightEnabled",long.class,boolean.class);
            enabledAt = accessible(state,"lightOnInSection",long.class);
            writable = accessible(state,"getDataLayerToWrite",long.class);
            fillAll = accessible(layer,"fill",int.class);
            empty = layer.getMethod("isEmpty");
            data = layer.getMethod("getData");
            copy = layer.getMethod("copy");
            fill = layer.getConstructor(int.class);
            explicit = layer.getConstructor(byte[].class);
        }

        void status(Section section, boolean empty) throws Exception { status.invoke(store,section.packed(),empty); }
        void retain(ChunkPos chunk, boolean retain) throws Exception { retention.invoke(store,new Section(chunk.x(),0,chunk.z()).packed(),retain); }
        void put(BlockPos position,int level) throws Exception { set.invoke(store,position.pack(),level); }
        void fill(Section section, int value) throws Exception { fillAll.invoke(writable.invoke(store, section.packed()), value); }
        void enabled(ChunkPos c, boolean lightOn) throws Exception { enable.invoke(store,new Section(c.x(),0,c.z()).packed(),lightOn); }
        void queue(Section section, int mode, int value, byte[] bytes) throws Exception {
            Object layer = mode == 0 ? null : mode == 1 ? fill.newInstance(value) : explicit.newInstance((Object)bytes.clone());
            schedule.invoke(store,section.packed(),layer);
        }
        BlockLightLayerStore.Publication publish() throws Exception {
            Set<Section> removed = setOf((Set<?>) removal.get(store));
            reconcile.invoke(store,(Object)null);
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
