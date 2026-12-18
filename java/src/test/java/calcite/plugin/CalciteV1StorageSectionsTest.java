package calcite.plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import static calcite.plugin.CalciteV1StorageSections.*;

public final class CalciteV1StorageSectionsTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final String SUPPLEMENTARY = "\ud800\udc00";
    private static final String PRIVATE_USE = "\ue000";

    public static void main(String[] args) throws IOException {
        nativeVectors();
        revisionsAndApply();
        invalidFormats();
        wireAdapter();
    }

    private static void nativeVectors() throws IOException {
        var before = new State(1, Map.of(0, bytes(0, 0), 1, bytes(1, 1), -1, bytes(7)),
                Map.of("ticks", bytes(0), "é", bytes(1, 0)));
        var after = new State(1, Map.of(0, bytes(2, 0), 1, bytes(1, 1), Integer.MIN_VALUE, bytes()),
                Map.of("height", bytes(1), "é", bytes(1, 0), SUPPLEMENTARY, bytes(8), PRIVATE_USE, bytes()));
        var delta = before.change(after, 2, false);
        var retry = before.change(after, 2, true);
        check(!delta.snapshot() && retry.snapshot());
        check(retry.replacesDelta(delta) && !delta.replacesDelta(retry));
        check(delta.sections().getLast().value().isEmpty());
        check(delta.sections().get(1).value().orElseThrow().bytes().length == 0);
        check(before.apply(delta) == Result.APPLIED);
        check(delta.matches(before) && retry.matches(before));
        check(before.sections().equals(after.sections()) && before.metadata().equals(after.metadata()));
        var explicitOrder = new Entry(0, Long.MIN_VALUE, true,
                List.of(section(9, 3), section(0), section(7, 4, 5)),
                List.of(field("b"), field("a", 4)));
        try (var stream = CalciteV1StorageSectionsTest.class.getResourceAsStream("storage-sections.hex")) {
            if (stream == null) throw new AssertionError("missing native storage-section fixture");
            var hex = new String(stream.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            check(hex.size() == 5);
            List<byte[]> actual = List.of(delta.encode(), retry.encode(), before.encodeSnapshot(),
                    wireRevision(0xfedcba9800000123L).bytes(), explicitOrder.encode());
            for (int i = 0; i < actual.size(); i++) bytesEqual(HEX.parseHex(hex.get(i)), actual.get(i));
        }
        eq((long) delta.encode().length, delta.encodedSize());
        eq((long) retry.encode().length, retry.encodedSize());
        eq(delta, decode(delta.encode(), false));
        eq(retry, decode(retry.encode(), true));
        eq(explicitOrder, decode(explicitOrder.encode(), true));
    }

    private static void revisionsAndApply() {
        var initial = new State();
        var desired = new State(0, Map.of(1, bytes(2)), Map.of("first", bytes()));
        var first = initial.change(desired, 1, false);
        check(first.snapshot());
        check(initial.apply(first) == Result.APPLIED);
        check(initial.apply(first) == Result.ALREADY_APPLIED);
        check(initial.apply(new Entry(3, 4, false, List.of(), List.of())) == Result.CONFLICT);
        check(initial.revision() == 1 && initial.sections().equals(desired.sections()));
        var noop = initial.change(initial, 2, false);
        check(noop.sections().isEmpty() && noop.metadata().isEmpty());
        check(initial.apply(noop) == Result.APPLIED);
        var wiped = initial.change(new State(), 3, true);
        check(initial.apply(wiped) == Result.APPLIED && initial.sections().isEmpty() && initial.metadata().isEmpty());

        check(readSnapshot(new State().encodeSnapshot()).revision() == 1);
        var high = new Entry(Long.MAX_VALUE, Long.MIN_VALUE, false, List.of(), List.of());
        check(new State(Long.MAX_VALUE, Map.of(), Map.of()).apply(high) == Result.APPLIED);
        eq(OptionalLong.of(-1), sectionRevision(wireRevision(-1)));
        eq(OptionalLong.empty(), sectionRevision(wireRevision(0)));
        byte[] badFence = wireRevision(4).bytes();
        badFence[8] = 7;
        eq(OptionalLong.empty(), sectionRevision(new CalciteV1StorageWire.Revision(badFence)));

        byte[] source = {8};
        var immutable = new Value(source);
        source[0] = 0;
        immutable.bytes()[0] = 0;
        eq(bytes(8), immutable);
    }

    private static void invalidFormats() {
        var no = List.<Section>of();
        var nas = List.<Metadata>of();
        var empty = new Entry(0, 1, true, no, nas);
        byte[] valid = empty.encode();
        refuse("truncated section revisions", () -> decode(new byte[15], true));
        refuse("truncated section word", () -> decode(Arrays.copyOf(valid, 19), true));
        refuse("trailing bytes", () -> decode(Arrays.copyOf(valid, valid.length + 1), true));
        refuse("invalid section revisions", () -> decode(valid, false));
        refuse("invalid section revisions", () -> new Entry(-1, 1, true, no, nas).encode());
        refuse("duplicate section slot", () -> new Entry(0, 1, true,
                List.of(section(1), section(1, 2)), nas).encode());
        refuse("invalid or duplicate metadata key", () -> new Entry(0, 1, true,
                no, List.of(field(""))).encode());
        refuse("invalid or duplicate metadata key", () -> new Entry(0, 1, true,
                no, List.of(field("a"), field("a"))).encode());
        refuse("a section snapshot cannot contain clears", () -> new Entry(0, 1, true,
                List.of(new Section(1, Optional.empty())), nas).encode());
        refuse("cannot name a base", () -> readSnapshot(new Entry(1, 2, true, no, nas).encode()));
        refuse("cannot be cleared", () -> decode(wire("000000000000000001000000000000000000000001000000ffffffff"), true));
        refuse("not UTF-8", () -> decode(wire("00000000000000000100000000000000000000000100000001000000ff00000000"), true));
        refuse("truncated section value",
                () -> decode(wire("000000000000000001000000000000000100000002000000feffffff"), true));
        refuse("truncated section word", () -> decode(wire("00000000000000000100000000000000ffffffff"), true));
        var tooLarge = new State(1, Map.of(0, new Value(new byte[MAX_SECTION_PAYLOAD])), Map.of());
        refuse("section snapshot is too large", tooLarge::encodeSnapshot);
    }

    private static void wireAdapter() {
        var state = new State(-1, Map.of(2, bytes(4)), Map.of("x", bytes(9)));
        var reply = new CalciteV1StorageWire.Found(wireRevision(-1), state.encodeSnapshot());
        var loaded = readProviderSnapshot(reply);
        eq(-1L, loaded.revision());
        eq(state.sections(), loaded.sections());
        eq(state.metadata(), loaded.metadata());
        refuse("mismatched revision", () -> readProviderSnapshot(
                new CalciteV1StorageWire.Found(wireRevision(1), state.encodeSnapshot())));
    }

    private static Section section(int slot, int... value) { return new Section(slot, Optional.of(bytes(value))); }
    private static Metadata field(String name, int... value) { return new Metadata(name, Optional.of(bytes(value))); }
    private static Value bytes(int... values) {
        byte[] data = new byte[values.length];
        for (int i = 0; i < values.length; i++) data[i] = (byte) values[i];
        return new Value(data);
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
    private static byte[] wire(String input) { return HEX.parseHex(input); }
    private static void bytesEqual(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError(HEX.formatHex(expected) + " != " + HEX.formatHex(actual));
    }
    private static void refuse(String expected, Runnable call) {
        try { call.run(); }
        catch (IllegalArgumentException actual) {
            if (actual.getMessage().contains(expected)) return;
            throw new AssertionError(expected + ": " + actual.getMessage(), actual);
        }
        throw new AssertionError("accepted: " + expected);
    }
}
