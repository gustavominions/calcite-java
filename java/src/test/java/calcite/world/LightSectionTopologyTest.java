package calcite.world;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import calcite.world.LightSectionTopology.Section;

public final class LightSectionTopologyTest {
    private static final String GOLDEN = "4eb43e36edfb954b2e13d09792ff9bac10045bb1450423a67a3d5a8471427641";
    private final MessageDigest digest = MessageDigest.getInstance("SHA-256");
    private final ByteBuffer word = ByteBuffer.allocate(Long.BYTES);
    private final boolean official;
    private LightSectionTopology own;
    private Vanilla vanilla;
    private int statuses, publications, comparisons;

    private LightSectionTopologyTest(boolean official) throws Exception {
        this.official = official;
        fresh();
    }

    public static void main(String[] args) throws Exception {
        new LightSectionTopologyTest(args.length == 1 && args[0].equals("--official")).run();
    }

    private void run() throws Exception {
        // Isolated source, all 26 neighbors, overlaid source, deferred and cancelled removal.
        var p = new Section(0, -4, 0);
        var side = new Section(1, -3, 1);
        status(p, false);
        require(own.pending().updating().size() == 27 && own.visibleSections().isEmpty(), "eager but not visible");
        require(own.pending().notificationTargets().size() == 125, "neighbors of all initialized layers notified");
        require(own.type(p) == LightSectionTopology.Type.LIGHT_AND_DATA && own.neighborCount(side) == 1, "raw bits");
        require(own.type(side) == LightSectionTopology.Type.LIGHT_ONLY, "lighting shell");
        publish();
        require(own.visible(p), "publishes tracked");
        status(p, false); // no-op
        status(p, true);
        require(own.type(p) == LightSectionTopology.Type.EMPTY && own.stores(p) && own.visible(p), "removed state, retained layer");
        require(own.pending().pendingRemoval().size() == 27, "deferred remove");
        status(p, false); // cancel deferred removal, do not notify again
        require(own.pending().pendingRemoval().isEmpty() && own.pending().changed().isEmpty(), "reactivation preserves existing layer");
        publish();
        status(side, false);
        require(own.neighborCount(side) == 1 && own.neighborCount(p) == 1, "other data contributes, self not counted");
        publish();
        status(p, true);
        require(own.visible(p) && own.type(p) == LightSectionTopology.Type.LIGHT_ONLY, "overlap shell retained");
        publish();
        status(side, true);
        publish();
        require(own.visibleSections().isEmpty(), "last source removes all");

        // Calx fixture input simply sets these statuses, without the omitted engine phase ops.
        try (var stream = getClass().getResourceAsStream("light-section-status-26.4.1.tsv");
             var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] f = line.split("\t");
                switch(f[0]) {
                    case "case" -> fresh();
                    case "run" -> publish();
                    case "status" -> status(new Section(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3])),
                            Integer.parseInt(f[4]) != 0);
                    default -> throw new AssertionError(line);
                }
            }
        }

        // Packed-coordinate seams, and true 26 adjacent data sections simultaneously.
        fresh();
        var edge = new Section((1 << 21) - 1, (1 << 19) - 1, -(1 << 21));
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            status(edge.offset(dx, dy, dz), false);
        require(own.neighborCount(edge) == 26, "full adjacency");
        publish();
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            status(edge.offset(dx, dy, dz), true);
        publish();

        fresh();
        var random = new Random(0x2604014cL);
        for (int i = 0; i < 300; i++) {
            var at = new Section(random.nextInt(7) - 3, random.nextInt(7) - 4, random.nextInt(7) - 3);
            boolean empty = random.nextBoolean();
            if (i % 17 == 0) column(at.x(), at.z(), List.of(-4, -3, 2, -3), empty);
            else status(at, empty);
            if (i % 3 == 0) publish();
        }
        publish();
        String hash = HexFormat.of().formatHex(digest.digest());
        require(GOLDEN.equals(hash) && statuses == 1180 && publications == 704 && comparisons == 1836,
                "pinned topology golden mismatch: " + hash);
        System.out.println("Light section topology " + (official ? "official Mojang matches" : "Java test")
                + ": status=" + statuses + ", publish=" + publications + ", checkpoints=" + comparisons + ", SHA-256=" + hash);
    }

    private void fresh() throws Exception {
        own = new LightSectionTopology();
        vanilla = official ? new Vanilla() : null;
        validate();
    }

    private void status(Section value, boolean empty) throws Exception {
        own.update(value, empty);
        if (official) vanilla.status(value, empty);
        statuses++;
        validate();
    }

    private void column(int x, int z, List<Integer> ys, boolean empty) throws Exception {
        own.updateColumn(x, z, ys, empty);
        if (official) for (int y : ys) vanilla.status(new Section(x,y,z),empty);
        statuses += ys.size();
        validate();
    }

    private void publish() throws Exception {
        var before = own.pending();
        var published = own.publish();
        if (official) {
            var expected = vanilla.pending();
            require(published.removed().equals(expected.pendingRemoval()), "removed sections");
            Set<Section> changed = new HashSet<>(expected.changed());
            changed.addAll(expected.pendingRemoval());
            require(published.changed().equals(changed), "published changed sections");
            vanilla.publish();
            require(published.notificationTargets().equals(vanilla.notifications), "onLightUpdate callback set");
        }
        require(published.removed().equals(before.pendingRemoval()), "published removed differ");
        put((long) 1);
        sections(published.removed());
        sections(published.changed());
        sections(published.notificationTargets());
        sections(published.visible());
        publications++;
        validate();
    }

    private void validate() throws Exception {
        var pending = own.pending();
        if (official) {
            var other = vanilla.pending();
            require(other.states().equals(pending.states()), "raw section data/neighbor state bits");
            require(other.updating().equals(pending.updating()), "updating section map");
            require(other.pendingRemoval().equals(pending.pendingRemoval()), "pending removal set");
            require(other.changed().equals(pending.changed()), "changed section set");
            require(other.notificationTargets().equals(pending.notificationTargets()), "affected sections");
            require(other.inconsistent() == pending.inconsistent(), "native work flag");
            require(vanilla.visible().equals(own.visibleSections()), "visible section map");
        }
        comparisons++;
        put(0);
        put(pending.states().size());
        for (var entry : pending.states().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparingLong(Section::packed))).toList()) {
            put(entry.getKey().packed()); put(entry.getValue());
        }
        sections(pending.updating()); sections(pending.pendingRemoval()); sections(pending.changed());
        sections(pending.notificationTargets()); sections(own.visibleSections()); put(pending.inconsistent() ? 1 : 0);
    }

    private void sections(Set<Section> sections) {
        put(sections.size());
        sections.stream().mapToLong(Section::packed).sorted().forEach(this::put);
    }

    private void put(long value) {
        word.clear(); word.putLong(value); digest.update(word.array());
    }

    private static void require(boolean success, String label) {
        if (!success) throw new AssertionError(label);
    }

    /** Reflection only in explicitly requested comparator mode; normal tests require no Mojang JARs. */
    private static final class Vanilla {
        final Object engine, state;
        final Method status, run;
        final Field stateBits, updating, visible, removal, changed, affected, inconsistent, layerMap;
        final Set<Section> notifications = new HashSet<>();

        Vanilla() throws Exception {
            Class<?> getter = Class.forName("net.minecraft.world.level.chunk.LightChunkGetter");
            Class<?> block = Class.forName("net.minecraft.world.level.lighting.BlockLightEngine");
            Class<?> engineClass = Class.forName("net.minecraft.world.level.lighting.LightEngine");
            Class<?> stateClass = Class.forName("net.minecraft.world.level.lighting.LayerLightSectionStorage");
            Class<?> sectionClass = Class.forName("net.minecraft.core.SectionPos");
            Class<?> maps = Class.forName("net.minecraft.world.level.lighting.DataLayerStorageMap");
            Method packed = sectionClass.getMethod("asLong");
            var proxy = Proxy.newProxyInstance(getter.getClassLoader(), new Class<?>[]{getter}, (proxyObject,m,a) -> {
                if (m.getName().equals("onLightUpdate")) {
                    notifications.add(Section.unpack((long) packed.invoke(a[1])));
                    return null;
                }
                throw new UnsupportedOperationException("topology comparison does not access chunks: " + m.getName());
            });
            engine = block.getConstructor(getter).newInstance(proxy);
            state = field(engineClass,"storage").get(engine);
            status = stateClass.getDeclaredMethod("updateSectionStatus",long.class,boolean.class);
            status.setAccessible(true);
            run = engineClass.getMethod("runLightUpdates");
            stateBits = field(stateClass,"sectionStates"); updating = field(stateClass,"updatingSectionData");
            visible = field(stateClass,"visibleSectionData"); removal = field(stateClass,"toRemove");
            changed = field(stateClass,"changedSections"); affected = field(stateClass,"sectionsAffectedByLightUpdates");
            inconsistent = field(stateClass,"hasInconsistencies"); layerMap = field(maps,"map");
        }

        void status(Section value, boolean empty) throws Exception { status.invoke(state,value.packed(),empty); }
        void publish() throws Exception {
            notifications.clear();
            require((int) run.invoke(engine) == 0, "topology-only comparison must not drain voxel queues");
        }

        LightSectionTopology.Pending pending() throws Exception {
            var bits = new HashMap<Section,Integer>();
            for (var entry : ((Map<?,?>)stateBits.get(state)).entrySet())
                bits.put(Section.unpack((Long)entry.getKey()), Byte.toUnsignedInt((Byte)entry.getValue()));
            return new LightSectionTopology.Pending(bits, keys(updating), set((Set<?>) removal.get(state)),
                    set((Set<?>) changed.get(state)), set((Set<?>)affected.get(state)), inconsistent.getBoolean(state));
        }
        Set<Section> visible() throws Exception { return keys(visible); }

        private Set<Section> keys(Field field) throws Exception { return set(((Map<?,?>)layerMap.get(field.get(state))).keySet()); }
        private static Set<Section> set(Set<?> keys) {
            Set<Section> result = new HashSet<>();
            for (Object key : keys) result.add(Section.unpack((Long) key));
            return result;
        }
        private static Field field(Class<?> owner, String key) throws Exception {
            Field field = owner.getDeclaredField(key);
            field.setAccessible(true);
            return field;
        }
    }
}
