package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.PlayJoinPackets;
import calcite.wire.ScalarItemStacks;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Exercises the live inventory service through the ABI, including event snapshot coexistence. */
public final class CalciteV1PlayerInventoryTest {
    private static final long PLAYER = 0x0100_0001_0000_0001L, OTHER = PLAYER + 1;
    private static final long WORLD = 0x0300_0001_0000_0000L, SNAPSHOT = 0x0580_0001_0000_0001L;
    private static final UUID ID = new UUID(1, 2);
    private CalciteV1PlayerInventoryTest() {}

    public static void main(String[] args) throws Exception {
        int stone = -1;
        var registry = ScalarItemStacks.builtin();
        for (int i = 0; i < registry.itemCount(); i++) {
            if (registry.item(i).key().equals("minecraft:stone")) { stone = i; break; }
        }
        if (stone < 0) throw new AssertionError("missing stock stone");
        var slots = new ArrayList<>(Collections.nCopies(41, Optional.<ScalarItemStacks.Stack>empty()));
        slots.set(0, Optional.of(new ScalarItemStacks.Stack(stone, 5, List.of())));
        slots.set(40, Optional.of(new ScalarItemStacks.Stack(stone, 1, List.of())));
        var owner = new Owner(slots);
        var controls = new CalciteV1PlayerControls(() -> owner);
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 1, 0);
        var invocation = new CalciteV1.Invocation(token, -1L, 1);
        var directory = new CalciteV1PlayerView(List.of(player(PLAYER, 7), player(OTHER, 8)),
                List.of(), null, List.of(), null, null);
        var admission = new CalciteV1AdmissionView(CalciteV1AdmissionView.Region.forOwner(7, WORLD), null);
        var event = new CalciteV1Core.EventInventory() {
            public byte[] input() { return new byte[0]; }
            public int set(String name, byte[] memory, long ptr, long len) { return -9; }
            public long snapshot() { return SNAPSHOT; }
            public int size() { return 1; }
            public byte[] item(int slot) { return new byte[]{42}; }
        };
        long handle;
        byte[] memory = new byte[1024];
        try (var loan = controls.begin("fixture", invocation, null, directory, admission);
             var core = CalciteV1Core.serviceLoan(invocation, "fixture", new byte[0], new byte[0],
                     null, null, null, null, null, directory, admission, false, event)) {
            core.bindHostServices(loan);
            eq(-2, core.dispatch(37, token, memory, WORLD, 0));
            eq(-11, core.dispatch(37, token, memory, OTHER, 0));
            eq(0, owner.reads);
            eq(0, core.dispatch(37, token, memory, PLAYER, 0));
            handle = word(memory, 0);
            eq(1, owner.reads);
            eq(0, core.dispatch(37, token, memory, PLAYER, 8));
            if (word(memory, 8) != handle) throw new AssertionError("repeated grant changed");
            eq(1, owner.reads);
            eq(41, core.dispatch(68, token, memory, handle));
            eq(1, core.dispatch(68, token, memory, SNAPSHOT));
            eq(1, core.dispatch(69, token, memory, SNAPSHOT, 0, 128, 64));
            eq(42, Byte.toUnsignedInt(memory[128]));
            int bytes = core.dispatch(69, token, memory, handle, 0, 128, 512);
            stack(memory, bytes, 5);
            // The loan keeps the owner snapshot captured at the first grant.
            slots.set(0, Optional.empty());
            bytes = core.dispatch(69, token, memory, handle, 0, 128, 512);
            stack(memory, bytes, 5);
            eq(0, core.dispatch(69, token, memory, handle, 1, 128, 512));
            bytes = core.dispatch(69, token, memory, handle, 40, 128, 512);
            stack(memory, bytes, 1);
            eq(-1, core.dispatch(69, token, memory, handle, 41, 128, 512));
            eq(-1, core.dispatch(69, token, memory, handle, 0xffff_ffffL, 128, 512));
            eq(-2, core.dispatch(68, token, memory, PLAYER));
            eq(-4, core.dispatch(70, token, memory, handle, 0, 128, 0));
            eq(-10, core.dispatch(70, token, memory, SNAPSHOT, 0, 128, 0));
        }
        try (var loan = controls.begin("fixture", invocation, null, directory, admission);
             var core = CalciteV1Core.serviceLoan(invocation, "fixture", new byte[0], new byte[0],
                     null, null, null, null, null, directory, admission, false, null)) {
            core.bindHostServices(loan);
            eq(-3, core.dispatch(68, token, memory, handle));
            eq(0, core.dispatch(37, token, memory, PLAYER, 0));
            if (word(memory, 0) == handle) throw new AssertionError("inventory handle reused");
            eq(0, core.dispatch(69, token, memory, word(memory, 0), 0, 128, 512));
        }
        System.out.println("CalciteV1PlayerInventoryTest: ok");
    }

    private static final class Owner implements PreparedCohortService.PluginPlayers {
        private final List<Optional<ScalarItemStacks.Stack>> slots;
        private int reads;
        Owner(List<Optional<ScalarItemStacks.Stack>> slots) { this.slots = slots; }
        public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID id) {
            reads++;
            return ID.equals(id) ? Optional.of(slots) : Optional.empty();
        }
        public Optional<PlayJoinPackets.Abilities> abilities(UUID id) { return Optional.empty(); }
        public boolean mode(UUID id, PlayJoinPackets.GameMode mode) { return false; }
        public boolean abilities(UUID id, PlayJoinPackets.Abilities abilities) { return false; }
    }

    private static CalciteV1PlayerView.Player player(long raw, long region) {
        return new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(raw, "Fixture", raw == PLAYER ? ID : new UUID(3, 4)),
                WORLD, 0, 64, 0, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, region, 0, 0, "", false);
    }
    private static void stack(byte[] memory, int length, int count) throws Exception {
        if (length <= 0) throw new AssertionError("missing stack");
        var tag = (NbtCodec.CompoundTag) NbtCodec.readNetwork(Arrays.copyOfRange(memory, 128, 128 + length));
        if (!(tag.children().get("count") instanceof NbtCodec.IntTag n) || n.value() != count
                || !(tag.children().get("id") instanceof NbtCodec.StringTag id) || !id.value().equals("minecraft:stone"))
            throw new AssertionError("incorrect stack: " + tag);
    }
    private static long word(byte[] memory, int at) { return ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).getLong(at); }
    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + " got " + actual);
    }
}
