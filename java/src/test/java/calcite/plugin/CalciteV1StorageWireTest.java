package calcite.plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static calcite.plugin.CalciteV1StorageWire.*;

public final class CalciteV1StorageWireTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final Position POS = new Position(-2, 513);
    private static final Key ENTITIES = new Key(Kind.ENTITIES, POS);
    private static final Key POI = new Key(Kind.POI, POS);
    private static final Revision BASE = revision(6);
    private static final Revision NEXT = revision(7);
    private static final long SEQUENCE = 0x0102030405060708L;

    public static void main(String[] args) throws IOException {
        requests();
        successes();
        errors();
        invalidReplies();
        copies();
    }

    private static void requests() throws IOException {
        var sectionMutation = new Mutation(1, Optional.of(BASE), NEXT);
        List<Request> cases = List.of(
                new Open(new Revision(new byte[16]), "d", 7, 42),
                new Open(BASE, "\u00e9:world", -1, -1),
                new Close(),
                new Read(ENTITIES),
                new Save(POI, mutation(Optional.empty(), revision(9)), wire("2a2b")),
                new Delete(POI, mutation(Optional.of(BASE), NEXT)),
                new Flush(SEQUENCE),
                new Presence(ENTITIES),
                new Scan(Kind.CHUNK),
                new ReadSections(POS),
                new SaveSections(POS, sectionMutation, false, wire("2a")),
                new SaveSections(POS, sectionMutation, true, wire("2a")));
        try (var fixture = CalciteV1StorageWireTest.class.getResourceAsStream("storage-wire-requests.hex")) {
            if (fixture == null) throw new AssertionError("missing native storage-wire fixture");
            var expected = new String(fixture.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            eq(cases.size(), expected.size());
            for (int i = 0; i < cases.size(); i++)
                bytes(wire(expected.get(i)), encodeRequest(cases.get(i)));
        }
    }

    private static void successes() {
        Request open = new Open(BASE, "d", 7, 42);
        eq(new Ok(), reply(open, "00"));
        eq(new Ok(), reply(open, "0000000000"));
        eq(new SectionDeltas(), reply(open, "0001000000"));
        eq(new Ok(), reply(new Close(), "00"));
        for (Request read : List.of(new Read(ENTITIES), new ReadSections(POS))) {
            eq(new Absent(), reply(read, "01"));
            var tombstone = (Found) reply(read, "00" + "06".repeat(16) + "00000000");
            eq(BASE, tombstone.revision());
            bytes(wire(""), tombstone.nbt());
            var found = (Found) reply(read, "00" + "07".repeat(16) + "020000002a2b");
            eq(NEXT, found.revision());
            bytes(wire("2a2b"), found.nbt());
        }
        for (Request write : writes()) {
            eq(new Conflict(), reply(write, "04"));
            eq(new Accepted(NEXT), reply(write, "00" + "07".repeat(16)));
        }
        eq(new Durable(-1), reply(new Flush(SEQUENCE), "00 ffffffffffffffff"));
        var bitmap = (Present) reply(new Presence(POI),
                "00 0807060504030201" + "00".repeat(112) + "ffffffffffffffff");
        eq(16, bitmap.bitmap().size());
        eq(SEQUENCE, bitmap.bitmap().getFirst());
        eq(-1L, bitmap.bitmap().getLast());
        eq(new Regions(List.of()), reply(new Scan(Kind.POI), "00 00000000"));
        eq(new Regions(List.of(POS, new Position(0, -1))),
                reply(new Scan(Kind.ENTITIES), "00 02000000 feffffff 01020000 00000000 ffffffff"));
    }

    private static void errors() {
        for (Request request : List.of(new Close(), new ReadSections(POS), writes().getFirst())) {
            eq(new Corrupt("bad"), reply(request, "02 03000000 626164"));
            eq(new Failed(true, ""), reply(request, "03 00 00000000"));
            eq(new Failed(false, "\u00e9"), reply(request, "03 01 02000000 c3a9"));
        }
    }

    private static void invalidReplies() {
        Request open = new Open(BASE, "d", 7, 42);
        for (String data : List.of("", "0001", "0003000000", "000100000000", "01", "04", "05",
                "02", "020000000000", "0201000000ff", "0202000000c080", "03",
                "0302 00000000", "0300 ffffffff", "0301 02000000 c3"))
            reject(open, data);
        reject(new Close(), "0001000000");
        for (Request read : List.of(new Read(POI), new ReadSections(POS))) {
            reject(read, "0100");
            reject(read, "00" + "06".repeat(15));
            reject(read, "00" + "06".repeat(16) + "000000002a");
            reject(read, "00" + "06".repeat(16) + "ffffffff");
        }
        for (Request write : writes()) {
            reject(write, "00" + "06".repeat(16));
            reject(write, "00" + "07".repeat(16) + "00");
            reject(write, "0400");
        }
        reject(new Flush(1), "0000000000000000");
        reject(new Presence(POI), "00" + "00".repeat(127));
        reject(new Scan(Kind.ENTITIES), "00 ffffffff");
        reject(new Scan(Kind.ENTITIES), "00 01000000" + "00".repeat(7));
        reject(new Scan(Kind.ENTITIES), "00 02000000" + "00".repeat(8));
    }

    private static void copies() {
        var bytes = new byte[16];
        var revision = new Revision(bytes);
        bytes[0] = 1;
        revision.bytes()[0] = 2;
        eq(new Revision(new byte[16]), revision);
        var payload = wire("2a");
        var save = new Save(POI, mutation(Optional.empty(), NEXT), payload);
        payload[0] = 0;
        save.nbt()[0] = 0;
        bytes(wire("2a"), save.nbt());
    }

    private static List<Request> writes() {
        var mutation = mutation(Optional.of(BASE), NEXT);
        return List.of(new Save(POI, mutation, wire("2a")), new Delete(POI, mutation),
                new SaveSections(POS, mutation, false, wire("2a")));
    }

    private static Mutation mutation(Optional<Revision> base, Revision next) {
        return new Mutation(SEQUENCE, base, next);
    }

    private static Revision revision(int value) {
        var data = new byte[16];
        Arrays.fill(data, (byte) value);
        return new Revision(data);
    }

    private static byte[] wire(String text) { return HEX.parseHex(text.replace(" ", "")); }
    private static Reply reply(Request request, String input) { return decodeReply(request, wire(input)).orElseThrow(); }
    private static void reject(Request request, String input) { eq(Optional.empty(), decodeReply(request, wire(input))); }

    private static void bytes(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError(HEX.formatHex(expected) + " != " + HEX.formatHex(actual));
    }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
