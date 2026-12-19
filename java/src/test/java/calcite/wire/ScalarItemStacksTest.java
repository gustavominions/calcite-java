package calcite.wire;

import calcite.wire.PlayContainerPackets.SlotUpdate;
import calcite.wire.PlayCreativeSlotPackets.UnsupportedStack;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.FlagValue;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.UnitValue;
import calcite.wire.ScalarItemStacks.Value;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static calcite.wire.ScalarItemStacks.Component.*;

public final class ScalarItemStacksTest {
    private static final short SLOT = 36;
    private static final int STONE = 1, SWORD = 1073;
    private static final String FIXTURE = "/calcite/wire/scalar-item-packets-native-26.4.1.tsv";

    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        registryDefaults(registry);
        Map<String, String[]> rows = fixtures();
        for (var row : rows.values()) check(registry, row);
        trustedConstruction(registry, rows);
        System.out.println("Scalar item stacks: 30 exact official packet bodies, two supported-format refusals, 1,686 native item defaults.");
    }

    private static void registryDefaults(ScalarItemStacks x) {
        equal(1686, x.itemCount(), "item registry size");
        equal(123, x.componentCount(), "component registry size");
        equal(3, x.componentId(DAMAGE), "damage network ID");
        equal(19, x.componentId(REPAIR_COST), "repair cost network ID");
        equal(4, x.componentId(UNBREAKABLE), "unbreakable network ID");
        equal(21, x.componentId(GLINT_OVERRIDE), "glint override network ID");
        equal("minecraft:diamond_sword", x.item(SWORD).key(), "sword registry entry");
        equal(1, x.item(SWORD).maximumStack(), "durable stack limit");
        equal(1561, x.item(SWORD).maximumDamage(), "actual sword durability");
        equal(64, x.item(STONE).maximumStack(), "ordinary stack limit");
        equal(null, x.item(STONE).defaults().get(DAMAGE), "stone has no damage prototype");
        equal(new NumberValue(0), x.item(SWORD).defaults().get(DAMAGE), "damage prototype");
    }

    private static Map<String, String[]> fixtures() throws Exception {
        Map<String, String[]> rows = new LinkedHashMap<>();
        var fixture = ScalarItemStacksTest.class.getResourceAsStream(FIXTURE);
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(fixture), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("#") || line.isBlank()) continue;
                var fields = line.split("\t", -1);
                equal(7, fields.length, "fixture column count");
                if (rows.putIfAbsent(fields[0], fields) != null) throw new AssertionError("duplicate case");
            }
        }
        equal(16, rows.size(), "native fixture count");
        return rows;
    }

    private static void check(ScalarItemStacks registry, String[] r) throws Exception {
        byte[] creative = HexFormat.of().parseHex(r[5]), outgoing = HexFormat.of().parseHex(r[6]);
        var envelope = PlayCreativeSlotPackets.read(creative);
        equal(SLOT, envelope.slot(), r[0] + " native signed slot");
        if (r[0].equals("unsupported-waxed")) {
            try {
                PlayCreativeSlotPackets.decodeStack(envelope, registry.creativeDecoder());
                throw new AssertionError("unsupported stock component decoded creatively");
            } catch (UnsupportedStack expected) {
                // A real, benign vanilla component not in the allowlist; don't turn it into an item.
            }
            rejects(() -> PlayContainerPackets.readSlot(outgoing, registry.slotCodec()), "unsupported stock component in slot frame");
            return;
        }

        Stack incoming = PlayCreativeSlotPackets.decodeStack(envelope, registry.creativeDecoder());
        SlotUpdate<Stack> read = PlayContainerPackets.readSlot(outgoing, registry.slotCodec());
        equal(new SlotUpdate<>(0, 128, SLOT, incoming), read, r[0] + " canonical patch across formats");
        equal(r[1], Integer.toString(incoming == null ? 0 : incoming.item()), r[0] + " native item");
        equal(r[2], Integer.toString(incoming == null ? 0 : incoming.count()), r[0] + " native count");
        var patch = new ArrayList<String>();
        var effective = new ArrayList<String>();
        for (Component c : List.of(DAMAGE, REPAIR_COST, UNBREAKABLE, GLINT_OVERRIDE)) {
            if (incoming != null) {
                for (Change change : incoming.patch()) {
                    if (change.component() == c) patch.add(c.key().substring("minecraft:".length()) + "=" + show(change.value()));
                }
            }
            effective.add(show(incoming == null ? null : registry.effective(incoming, c)));
        }
        equal(r[3], String.join(",", patch), r[0] + " native component additions and removals");
        equal(r[4], String.join(",", effective), r[0] + " native effective values");
        equal(r[5], hex(registry.writeCreative(SLOT, incoming)), r[0] + " exact creative body");
        equal(r[6], hex(PlayContainerPackets.writeSlot(read, registry.slotCodec())), r[0] + " exact clientbound body");
        rejects(() -> PlayCreativeSlotPackets.decodeStack(
                PlayCreativeSlotPackets.read(Arrays.copyOf(creative, creative.length - 1)), registry.creativeDecoder()),
                "truncated stock creative body");
        rejects(() -> PlayContainerPackets.readSlot(Arrays.copyOf(outgoing, outgoing.length + 1), registry.slotCodec()),
                "trailing bytes in a clientbound slot body");
    }

    private static void trustedConstruction(ScalarItemStacks registry, Map<String, String[]> expected) throws Exception {
        var authored = new Stack(SWORD, 1, List.of(new Change(REPAIR_COST, new NumberValue(130)),
                new Change(GLINT_OVERRIDE, new FlagValue(false)), new Change(UNBREAKABLE, UnitValue.INSTANCE),
                new Change(DAMAGE, new NumberValue(6))));
        equal(expected.get("four-scalar-order")[5], hex(registry.writeCreative(SLOT, authored)), "independently authored creative order");
        equal(expected.get("four-scalar-order")[6], hex(PlayContainerPackets.writeSlot(
                new SlotUpdate<>(0, 128, SLOT, authored), registry.slotCodec())), "independently authored slot order");

        var mixed = new Stack(SWORD, 1, List.of(new Change(REPAIR_COST, null), new Change(DAMAGE, new NumberValue(6)),
                new Change(GLINT_OVERRIDE, new FlagValue(true)), new Change(UNBREAKABLE, null)));
        equal(expected.get("mixed-add-remove")[5], hex(registry.writeCreative(SLOT, mixed)),
                "limited scalar removals follow additions; absent removal elides");

        var duplicates = new Stack(SWORD, 1, List.of(new Change(REPAIR_COST, new NumberValue(3)),
                new Change(DAMAGE, new NumberValue(8)), new Change(REPAIR_COST, new NumberValue(11))));
        equal(List.of(new Change(REPAIR_COST, new NumberValue(11)), new Change(DAMAGE, new NumberValue(8))),
                registry.normalize(duplicates).patch(), "updated component keeps its initial insertion position");
        equal(new NumberValue(11), registry.effective(duplicates, REPAIR_COST), "last value is effective before normalization");
        rejects(() -> registry.normalize(new Stack(SWORD, 1, List.of(new Change(REPAIR_COST, new NumberValue(-1))))),
                "trusted value must match the native nonnegative scalar range");
        rejects(() -> registry.normalize(new Stack(SWORD, 1, List.of(new Change(GLINT_OVERRIDE, new NumberValue(1))))),
                "typed constructor input cannot masquerade as a native boolean");
    }

    private static String show(Value v) {
        return switch (v) {
            case null -> "-";
            case NumberValue n -> Integer.toString(n.value());
            case FlagValue f -> Boolean.toString(f.value());
            case UnitValue ignored -> "unit";
            case ScalarItemStacks.EnchantmentValue ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.BundleValue ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.ContainerValue ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.DisplayProfile ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.ItemLiteral ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.ItemLore ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.FoodValue ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.PotionValue ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.HiveOccupants ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.WritableBook ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.WrittenBook ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.ItemName ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.ItemModel ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.ItemRarity ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.BreakSound ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.DyeColor ignored -> throw new AssertionError("not an allowed scalar");
            case ScalarItemStacks.DyedColor ignored -> throw new AssertionError("not an allowed scalar");
        };
    }
    private static String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }

    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe action, String what) throws Exception {
        try { action.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError(what);
    }
    private static void equal(Object want, Object got, String where) {
        if (!Objects.equals(want, got)) throw new AssertionError(where + ": expected " + want + ", got " + got);
    }
}
