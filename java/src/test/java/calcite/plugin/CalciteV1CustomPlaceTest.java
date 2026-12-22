package calcite.plugin;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import static calcite.plugin.CalciteV1.*;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1CustomPlaceTest {
    private static final ContextToken LOAD = ContextToken.make(Scope.GLOBAL, true, 1, 0);
    private static final ContextToken CALL = ContextToken.make(Scope.GLOBAL, false, 2, 0);
    private static final long FEATURES = 1 | 1 << 10, CAPS = 1 | 1 << 5;
    private static final StringTag WORLD = new StringTag("minecraft:overworld");
    private static final ListTag POS = new ListTag(6, List.of(new DoubleTag(1.5), new DoubleTag(64), new DoubleTag(-2.5)));
    private static final ListTag TURN = new ListTag(5, List.of(new FloatTag(90), new FloatTag(0)));
    private static final CompoundTag SHORT = new CompoundTag(Map.of("world", WORLD, "pos", POS));
    private static final CompoundTag FULL = new CompoundTag(Map.of("world", WORLD, "pos", POS, "rotation", TURN));
    private static final CompoundTag EMPTY = new CompoundTag(Map.of());

    private static void eq(int expected, int got) {
        if (expected != got) throw new AssertionError("expected " + expected + ", got " + got);
    }
    private static byte[] nbt(Tag tag) {
        try { return NbtCodec.writeNetwork(tag); }
        catch (IOException bad) { throw new AssertionError(bad); }
    }
    private static int edit(CalciteV1Core core, Tag tag) {
        byte[] value = nbt(tag), memory = new byte[1 + value.length];
        memory[0] = 'v';
        System.arraycopy(value, 0, memory, 1, value.length);
        return core.dispatch(77, CALL, memory, 0, 1, 1, value.length);
    }

    private static final class Fixture {
        private final CalciteV1CustomEvents.Host host = new CalciteV1CustomEvents.Host(this::receive);
        private final long id;
        private int calls;
        private Tag edit, reject;
        private boolean rollback;

        Fixture(String type) {
            var stage = host.stage("owner");
            var spec = new CompoundTag(Map.of("type", new StringTag(type), "mutable", new ByteTag((byte)1)));
            byte[] schema = nbt(new CompoundTag(Map.of("v", spec)));
            byte[] memory = new byte[schema.length + 5];
            memory[0] = 'e';
            System.arraycopy(schema, 0, memory, 1, schema.length);
            var binding = new CalciteV1EventRegistration.Binding(0, Map.of());
            var load = new Invocation(LOAD, CAPS, FEATURES);
            var plan = CalciteV1EventRegistration.lend(load, "owner", binding, core -> {
                core.bindCustomEvents(stage, null);
                return core.dispatch(78, LOAD, memory, 0, 1, 1, schema.length, 1 + schema.length);
            });
            eq(0, plan.status());
            host.accept(stage, plan.plan().orElseThrow());
            id = ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).getInt(1 + schema.length);
            eq(65536, (int)id);
            var listen = host.stage("listener");
            var subscribed = CalciteV1EventRegistration.lend(load, "listener",
                    new CalciteV1EventRegistration.Binding(0, host.liveOwners()),
                    core -> core.dispatch(74, LOAD, memory, id, 1, 0));
            eq(0, subscribed.status());
            host.accept(listen, subscribed.plan().orElseThrow());
        }

        private int receive(CalciteV1EventRegistration.Route route, CalciteV1CustomEvents.Call event) {
            calls++;
            if (!route.plugin().equals("listener")) throw new AssertionError("wrong recipient");
            if (edit != null || reject != null) {
                try (var core = CalciteV1Core.serviceLoan(new Invocation(CALL, CAPS, FEATURES),
                        route.plugin(), event.input(), new byte[0], null, null, null, null,
                        null, null, null, false, event)) {
                    if (reject != null) eq(-1, edit(core, reject));
                    if (edit != null) eq(0, edit(core, edit));
                }
            }
            return rollback ? -10 : 0;
        }

        void check(Tag value, boolean valid) {
            byte[] input = nbt(new CompoundTag(Map.of("v", value)));
            byte[] memory = Arrays.copyOf(input, input.length + 2048);
            int before = calls, out = input.length;
            try (var core = new CalciteV1Core(new Invocation(CALL, CAPS, FEATURES), "owner", new byte[0])) {
                core.bindCustomEvents(null, host.fire());
                int count = core.dispatch(79, CALL, memory, id, 0, input.length, out, 2048);
                eq(before + (valid ? 1 : 0), calls);
                if (!valid) {
                    eq(-1, count);
                    if (!Arrays.equals(memory, out, memory.length, new byte[2048], 0, 2048))
                        throw new AssertionError("rejected payload changed caller memory");
                    return;
                }
                byte[] expected = edit == null || rollback ? input : nbt(new CompoundTag(Map.of("v", edit)));
                eq(1 + expected.length, count);
                eq(0, memory[out]);
                if (!Arrays.equals(expected, 0, expected.length, memory, out + 1, out + count))
                    throw new AssertionError("unexpected event payload");
            }
        }
    }

    public static void main(String[] args) {
        var place = new Fixture("Place");
        place.check(SHORT, true);
        place.check(FULL, true);
        place.check(new CompoundTag(Map.of("world", WORLD, "pos", POS, "extra", new IntTag(2))), true);
        for (Tag invalid : List.of(EMPTY, new IntTag(1), WORLD, new CompoundTag(Map.of("world", WORLD)),
                new CompoundTag(Map.of("pos", POS)), new CompoundTag(Map.of("world", new IntTag(1), "pos", POS)),
                new CompoundTag(Map.of("world", WORLD, "pos", new ListTag(6, POS.elements().subList(0,2)))),
                new CompoundTag(Map.of("world", WORLD, "pos", new ListTag(3, List.of(new IntTag(1),new IntTag(2),new IntTag(3))))),
                new CompoundTag(Map.of("world", WORLD, "pos", new IntTag(1))),
                new CompoundTag(Map.of("world", WORLD, "pos", POS, "rotation", new ListTag(5, TURN.elements().subList(0,1)))),
                new CompoundTag(Map.of("world", WORLD, "pos", POS, "rotation", new ListTag(6, POS.elements().subList(0,2)))),
                new CompoundTag(Map.of("world", WORLD, "pos", POS, "rotation", new IntTag(1))))) place.check(invalid, false);
        place.reject = EMPTY;
        place.check(SHORT, true);
        place.edit = FULL;
        place.check(SHORT, true);
        place.rollback = true;
        place.check(SHORT, true);
        for (String type : List.of("List<Place>", "list:Place")) {
            var places = new Fixture(type);
            places.check(new ListTag(10, List.of(SHORT, FULL)), true);
            places.check(new ListTag(10, List.of(SHORT, EMPTY)), false);
            places.check(new ListTag(0, List.of()), true);
        }
        new Fixture("MyOpaqueType").check(new IntTag(1), true);
        System.out.println("custom Place: shape, lists, field edits and rollback passed");
    }
}
