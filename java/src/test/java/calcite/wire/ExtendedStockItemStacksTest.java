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
import java.util.Objects;

import static calcite.wire.ScalarItemStacks.Component.*;

public final class ExtendedStockItemStacksTest {
    private static final String PREFIX = "/calcite/wire/extended-stock-item-";
    private static final short SLOT = 36;
    private static final int STATE = 128;

    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        equal(1, registry.componentId(MAX_STACK_SIZE), "stock max stack size ID");
        equal(2, registry.componentId(MAX_DAMAGE), "stock max damage ID");
        equal(121, registry.componentId(WAXED), "stock waxed ID");

        for (int i = 0; i < registry.itemCount(); i++) {
            var facts = registry.item(i);
            equal(new NumberValue(facts.maximumStack()), facts.defaults().get(MAX_STACK_SIZE), facts.key() + " stack prototype");
            Value maximumDamage = facts.maximumDamage() == 0 ? null : new NumberValue(facts.maximumDamage());
            equal(maximumDamage, facts.defaults().get(MAX_DAMAGE), facts.key() + " durability prototype");
            equal(null, facts.defaults().get(WAXED), facts.key() + " lacks stock waxed marker");
        }

        var original = table("calcite");
        var fixtures = table("packets-native");
        var cases = table("cases");
        equal(30, cases.size(), "known cases");
        equal(cases.keySet(), fixtures.keySet(), "native rows match inputs");
        var codec = registry.extendedClientboundCodec();
        int positives = 0, formatRefusals = 0, legacyCreativeRefusals = 0, originalCount = 0;
        for (var e : cases.entrySet()) {
            var name = e.getKey();
            var row = fixtures.get(name);
            equal(11, row.length, "native fixture column count");
            var slot = hex(row[8]);
            var cursor = hex(row[9]);
            if (!row[10].equals("-")) {
                var creative = PlayCreativeSlotPackets.read(hex(row[10]));
                equal(SLOT, creative.slot(), name + " local creative envelope");
                unsupported(() -> PlayCreativeSlotPackets.decodeStack(creative, registry.creativeDecoder()), name + " creative allowlist remains closed");
                legacyCreativeRefusals++;
            }
            if (name.startsWith("unsupported-")) {
                rejects(() -> PlayContainerPackets.readSlot(slot, codec), name + " slot refuses non-subset");
                rejects(() -> PlayContainerPackets.readCursor(cursor, codec), name + " cursor refuses non-subset");
                formatRefusals += 2;
                continue;
            }
            var caseInput = e.getValue();
            int item = Integer.parseInt(row[1]);
            int count = Integer.parseInt(caseInput[2]);

            // Independently author patches using the scenario input, not by decoding the native bytes.
            var authored = count == 0 ? null : new Stack(item, count, changes(caseInput[3]));
            var fromSlot = PlayContainerPackets.readSlot(slot, codec);
            var fromCursor = PlayContainerPackets.readCursor(cursor, codec);
            equal(new SlotUpdate<>(0, STATE, SLOT, fromCursor), fromSlot, name + " envelope and canonical stack");
            equal(count, fromCursor == null ? 0 : fromCursor.count(), name + " count");
            if (fromCursor != null) equal("minecraft:" + caseInput[1], registry.item(fromCursor.item()).key(), name + " registry name");
            equal(row[8], show(PlayContainerPackets.writeSlot(new SlotUpdate<>(0, STATE, SLOT, authored), codec)), name + " exact authored slot bytes");
            equal(row[9], show(PlayContainerPackets.writeCursor(authored, codec)), name + " exact authored cursor bytes");
            equal(row[9], show(PlayContainerPackets.writeCursor(fromCursor, codec)), name + " exact canonical round trip");
            rejects(() -> PlayContainerPackets.readSlot(Arrays.copyOf(slot, slot.length + 1), codec), name + " reject trailing bytes");
            rejects(() -> PlayContainerPackets.readCursor(Arrays.copyOf(cursor, cursor.length - 1), codec), name + " reject truncated bytes");
            positives += 2;

            var maxStack = value(registry, fromCursor, MAX_STACK_SIZE);
            var maxDamage = value(registry, fromCursor, MAX_DAMAGE);
            var rawDamage = value(registry, fromCursor, DAMAGE);
            var verdict = Objects.requireNonNullElse(registry.scalarLimitError(authored), "valid");
            var effective = List.of(Integer.toString(maxStack == null ? 1 : maxStack.value()), Boolean.toString(maxStack != null),
                    Boolean.toString(maxDamage != null), Integer.toString(maxDamage == null ? 0 : maxDamage.value()),
                    Integer.toString(rawDamage == null || maxDamage == null ? 0 : Math.min(rawDamage.value(), maxDamage.value())),
                    verdict);
            equal(Arrays.asList(row).subList(2, 8), effective, name + " strict checks and projected effective fields from vanilla");
            equal(Arrays.asList(original.get(name)).subList(1, 7), effective, name + " original Calcite projection");
            originalCount++;

            if (!row[10].equals("-")) {
                rejects(() -> PlayContainerPackets.readSlot(slot, registry.slotCodec()), name + " legacy slot allowlist remains closed");
                rejects(() -> registry.writeCreative(SLOT, authored), name + " cannot encode extended creative stacks");
                rejects(() -> PlayContainerPackets.writeCursor(authored, registry.slotCodec()), name + " cannot encode in legacy slot modes");
            }
        }
        equal(56, positives, "exact official bytes");
        equal(4, formatRefusals, "unsupported native clientbound bodies");
        equal(22, legacyCreativeRefusals, "native creative bodies refused by unchanged allowlist");
        equal(28, originalCount, "three-way strict observations");
        bounds(registry);
        System.out.println("Extended stock items: 56 exact official clientbound bodies, 28 three-way strict limit projections, "
                + "4 unsupported clientbound and 22 legacy creative refusals.");
    }

    private static void bounds(ScalarItemStacks registry) throws Exception {
        var codec = registry.extendedClientboundCodec();
        rejects(() -> PlayContainerPackets.writeCursor(new Stack(1, 1, List.of(new Change(MAX_STACK_SIZE, new NumberValue(0)))), codec),
                "max stack size below persistent range");
        rejects(() -> PlayContainerPackets.writeCursor(new Stack(1, 1, List.of(new Change(MAX_STACK_SIZE, new NumberValue(100)))), codec),
                "max stack size above persistent range");
        rejects(() -> PlayContainerPackets.writeCursor(new Stack(1, 1, List.of(new Change(MAX_DAMAGE, new NumberValue(0)))), codec),
                "max damage below persistent range");
        rejects(() -> PlayContainerPackets.writeCursor(new Stack(1, 1, List.of(new Change(WAXED, new FlagValue(true)))), codec),
                "unit is not a flag byte");
        rejects(() -> PlayContainerPackets.writeCursor(new Stack(1686, 1, List.of()), codec),
                "item outside stock snapshot");
        var r = new PacketReader(new PacketWriter().varInt(1).varInt(1).varInt(1).varInt(0).varInt(123).toByteArray());
        rejects(() -> codec.read(r), "component outside stock snapshot");
    }

    private static NumberValue value(ScalarItemStacks registry, Stack stack, Component type) {
        return stack == null ? null : (NumberValue) registry.effective(stack, type);
    }
    private static List<Change> changes(String source) {
        var result = new ArrayList<Change>();
        if (source.equals("-")) return result;
        for (String entry : source.split(",")) {
            var kv = entry.split("=", -1);
            var type = Arrays.stream(Component.values()).filter(c -> c.key().equals("minecraft:" + kv[0])).findFirst().orElseThrow();
            Value value = switch (kv[1]) {
                case "-" -> null;
                case "unit" -> UnitValue.INSTANCE;
                case "true", "false" -> new FlagValue(Boolean.parseBoolean(kv[1]));
                default -> new NumberValue(Integer.parseInt(kv[1]));
            };
            result.add(new Change(type, value));
        }
        return result;
    }
    private static LinkedHashMap<String, String[]> table(String name) throws Exception {
        var stream = ExtendedStockItemStacksTest.class.getResourceAsStream(PREFIX + name + "-26.4.1.tsv");
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, name), StandardCharsets.UTF_8))) {
            var out = new LinkedHashMap<String, String[]>();
            for (String line; (line = r.readLine()) != null;) {
                if (line.startsWith("#") || line.isBlank()) continue;
                var fields = line.split("\t", -1);
                if (out.putIfAbsent(fields[0], fields) != null) throw new AssertionError("duplicate native case " + fields[0]);
            }
            return out;
        }
    }
    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void unsupported(Probe probe, String why) throws Exception {
        try { probe.run(); } catch (UnsupportedStack expected) { return; }
        throw new AssertionError(why);
    }
    private static void rejects(Probe probe, String why) throws Exception {
        try { probe.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError(why);
    }
    private static byte[] hex(String s) { return HexFormat.of().parseHex(s); }
    private static String show(byte[] bytes) { return HexFormat.of().formatHex(bytes); }
    private static void equal(Object want, Object got, String why) {
        if (!Objects.equals(want, got)) throw new AssertionError(why + ": expected " + want + ", got " + got);
    }
}
