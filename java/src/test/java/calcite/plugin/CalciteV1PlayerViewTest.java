package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

public final class CalciteV1PlayerViewTest {
    private static final long ALICE = 0x0100_0001_0000_0007L, FORWARDED = ALICE + 1, NET_PLAYER = ALICE + 3,
            CONFIGURING = ALICE + 4, ARCHIVED = 0x0100_0001_8000_0003L, WORLD = 0x0300_0001_0000_0000L;
    private static final UUID ID = new UUID(0x0123456789abcdefL, 0xfedcba9876543210L), FORWARDED_ID = new UUID(1, 2),
            ARCHIVE_ID = new UUID(3, 4), NET_ID = new UUID(5, 6), JOIN_ID = new UUID(7, 8);
    private static final List<CalciteV1PlayerView.Player> TICK = List.of(
            player(ALICE, "ALICE", ID, 3.25, -64, -0.0, 3, 50, ""),
            player(FORWARDED, "Éclair", FORWARDED_ID, 1, 2, 3, 0, 12, "Old"));
    private static final List<CalciteV1PlayerView.Cached> CACHE = List.of(
            new CalciteV1PlayerView.Cached(0x8000_0002L, "Alice", ID),
            new CalciteV1PlayerView.Cached(0x8000_0003L, "Archived", ARCHIVE_ID));
    private static final List<CalciteV1PlayerView.Player> NET = List.of(
            player(NET_PLAYER, "OldNet", NET_ID, 0, 0, 0, 0, 50, ""));
    private static final CalciteV1PlayerView.Identity JOIN = new CalciteV1PlayerView.Identity(CONFIGURING, "Joiner", JOIN_ID);
    private CalciteV1PlayerViewTest() {}

    public static void main(String[] args) throws Exception {
        var playerView = new CalciteV1PlayerView(TICK, CACHE, NET, List.of(), JOIN, null);
        byte[] mem = new byte[256];
        var global = token(CalciteV1.Scope.GLOBAL);
        try (var core = core(global, playerView)) {
            eq(-14, core.dispatch(25, global, mem, -1, 15, -1));
            eq(-1, core.dispatch(25, global, mem, -1, 16, 0));
            mem[90] = (byte) 0xff;
            eq(-13, core.dispatch(26, global, mem, 90, 1, -1));
            eq(-1, byName(core, global, mem, "Alice", 249));
            eq(0, byName(core, global, mem, "aLiCe", 248));
            word(ALICE, mem, 248);
            emitUuid(ID, mem);
            eq(0, core.dispatch(25, global, mem, 0, 16, 248));
            word(ALICE, mem, 248);
            eq(0, byName(core, global, mem, "ÉCLAIR", 248));
            word(FORWARDED, mem, 248);
            eq(0, byName(core, global, mem, "ARCHIVED", 248));
            word(ARCHIVED, mem, 248);
            emitUuid(ARCHIVE_ID, mem);
            eq(0, core.dispatch(25, global, mem, 0, 16, 248));
            word(ARCHIVED, mem, 248);
            eq(-9, byName(core, global, mem, "does-not-exist", 248));
            eq(1, core.dispatch(29, global, mem, ALICE));
            eq(0, core.dispatch(29, global, mem, ARCHIVED));
            eq(0, core.dispatch(29, global, mem, ALICE ^ (1L << 32))); // stale session is offline
            eq(-2, core.dispatch(29, global, mem, WORLD));
            eq(-3, core.dispatch(27, global, mem, ALICE ^ (1L << 32), 0, 48));
            eq(-2, core.dispatch(27, global, mem, WORLD, -1, 1));
            eq(8, core.dispatch(27, global, mem, ARCHIVED, 90, 30));
            text("Archived", mem, 90);
            eq(7, core.dispatch(27, global, mem, FORWARDED, 90, 30));
            text("Éclair", mem, 90);
            eq(16, core.dispatch(28, global, mem, ALICE, -1, 0));
            eq(16, core.dispatch(135, global, mem, 170, 16));
            uuid(ID, mem, 170);
            eq(16, core.dispatch(28, global, mem, ARCHIVED, 170, 16));
            uuid(ARCHIVE_ID, mem, 170);
            eq(-1, core.dispatch(12, global, mem, 240, 20));
            eq(176, core.dispatch(12, global, mem, -1, 0));
            eq(176, core.dispatch(135, global, mem, 0, 176));
            var listing = Arrays.copyOf(mem, 176);
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(listing));
            if (!digest.equals("3e7aaaa3906941ed71666b71a82ff2f43b06ecdfc34623da2a3c29584905c6a2"))
                throw new AssertionError("wire listing changed: " + digest);
        }
        var net = token(CalciteV1.Scope.NET);
        try (var core = core(net, playerView)) {
            eq(88, core.dispatch(12, net, mem, 0, 88));
            word(NET_PLAYER, mem, 0);
            eq(0, byName(core, net, mem, "OldNet", 248));
            word(NET_PLAYER, mem, 248);
            eq(-9, byName(core, net, mem, "Alice", 248));
            eq(-9, byName(core, net, mem, "Archived", 248));
            eq(-9, byName(core, net, mem, "Joiner", 248));
            emitUuid(JOIN_ID, mem);
            eq(-9, core.dispatch(25, net, mem, 0, 16, 248));
            eq(0, core.dispatch(29, net, mem, CONFIGURING));
            eq(6, core.dispatch(27, net, mem, CONFIGURING, 0, 64));
            text("Joiner", mem, 0);
            eq(16, core.dispatch(28, net, mem, CONFIGURING, 0, 64));
            uuid(JOIN_ID, mem, 0);
        }
        var permission = new CalciteV1PlayerView(TICK, CACHE, NET, List.of(), JOIN,
                new CalciteV1PlayerView.PermissionSubject(ALICE, ID));
        try (var core = core(global, permission); var absent = core(net,
                new CalciteV1PlayerView(TICK, CACHE, null, List.of(), JOIN, null))) {
            eq(-6, core.dispatch(12, global, mem, 0, 0));
            eq(-6, core.dispatch(29, global, mem, ALICE));
            eq(-6, byName(core, global, mem, "Alice", 248));
            eq(-3, core.dispatch(27, global, mem, ALICE, 0, 30));
            eq(-3, core.dispatch(28, global, mem, FORWARDED, 0, 30));
            eq(16, core.dispatch(28, global, mem, ALICE, 0, 30));
            uuid(ID, mem, 0);
            eq(-6, absent.dispatch(12, net, mem, 0, 0));
            eq(6, absent.dispatch(27, net, mem, CONFIGURING, 0, 32));
        }
        var worldgen = token(CalciteV1.Scope.WORLDGEN);
        try (var core = core(worldgen, playerView)) { eq(-5, core.dispatch(29, worldgen, mem, ALICE)); }
        System.out.println("CalciteV1PlayerViewTest: ok (176 golden bytes, profiles, net peer and permission routing)");
    }

    private static CalciteV1PlayerView.Player player(long raw, String name, UUID id, double x, double y, double z,
                                                     int gm, int ping, String fallback) {
        return new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(raw, name, id), WORLD, x, y, z, gm, ping,
                new CalciteV1PlayerView.WireName(fallback.getBytes(StandardCharsets.US_ASCII), fallback.length()), 0);
    }
    private static CalciteV1.ContextToken token(CalciteV1.Scope scope) { return CalciteV1.ContextToken.make(scope, false, 7, 0); }
    private static CalciteV1Core core(CalciteV1.ContextToken token, CalciteV1PlayerView view) {
        return new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), "player-fixture", new byte[0], new byte[0], null, null, null, view);
    }
    private static void emitUuid(UUID id, byte[] dest) { ByteBuffer.wrap(dest).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()); }
    private static void uuid(UUID id, byte[] dest, int off) {
        word(id.getMostSignificantBits(), dest, off); word(id.getLeastSignificantBits(), dest, off + 8);
    }
    private static int byName(CalciteV1Core core, CalciteV1.ContextToken token, byte[] mem, String name, long out) {
        var bytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(bytes, 0, mem, 0, bytes.length);
        return core.dispatch(26, token, mem, 0, bytes.length, out);
    }
    private static void text(String value, byte[] mem, int offset) {
        byte[] expected = value.getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(expected, Arrays.copyOfRange(mem, offset, offset + expected.length))) throw new AssertionError("name bytes");
    }
    private static void word(long expected, byte[] mem, int offset) {
        long got = ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(offset);
        if (expected != got) throw new AssertionError("expected " + Long.toHexString(expected) + " got " + Long.toHexString(got));
    }
    private static void eq(int expected, int got) { if (expected != got) throw new AssertionError("expected " + expected + " got " + got); }
}
