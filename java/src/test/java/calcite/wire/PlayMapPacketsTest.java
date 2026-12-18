package calcite.wire;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import static calcite.wire.PlayMapPackets.*;

public final class PlayMapPacketsTest {
    private static final int ID = 0x35;
    private static final Decoration BANNER = new Decoration(21, (byte)16, (byte)18, (byte)8,
            Optional.of(new NbtCodec.StringTag("Nørth 🧭")));
    private static final Decoration PLAYER = marker(0, -29, 36, 4);
    private static final Decoration OFF_MAP = marker(6, -128, 36, 4);
    private static final Decoration CENTER = marker(0, 0, 0, 4);

    static List<Update> fixture() {
        byte[] full = new byte[PIXELS];
        full[0] = 1; full[12 + 126 * SIDE] = (byte)255; full[PIXELS - 1] = 127;
        var first = value(300, 0, false, Optional.of(List.of(BANNER, PLAYER)), new ColorPatch(0, 0, SIDE, SIDE, full));
        var edge = value(300, 0, false, Optional.empty(), new ColorPatch(126, 126, 2, 2, new byte[]{(byte)128, 0, 0, 64}));
        var off = value(300, 0, false, Optional.of(List.of(BANNER, OFF_MAP)), null);
        var single = value(300, 0, false, Optional.empty(), new ColorPatch(127, 0, 1, 1, new byte[]{(byte)254}));
        var second = value(16384, 2, false, Optional.of(List.of(CENTER)), new ColorPatch(0, 0, SIDE, SIDE, new byte[PIXELS]));
        var clear = value(16384, 2, false, Optional.of(List.of()), null);
        var locked = value(16385, 2, true, Optional.of(List.of(CENTER)), new ColorPatch(0, 0, SIDE, SIDE, new byte[PIXELS]));
        return List.of(first, edge, off, single, second, clear, locked);
    }

    public static void main(String[] args) throws Exception {
        var typed = fixture();
        if (args.length == 2 && args[0].equals("--emit")) {
            try (var out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                for (var u : typed) {
                    byte[] body = u.encode();
                    out.writeInt(body.length); out.write(body);
                }
            }
            return;
        }
        List<byte[]> nativeBodies;
        try (var gz = new GZIPInputStream(Objects.requireNonNull(PlayMapPacketsTest.class
                .getResourceAsStream("/wire/map-wire-779.hex.gz")));
             var reader = new BufferedReader(new InputStreamReader(gz, StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size() == typed.size(), "original map holder fixture count");
        byte[] first = new byte[PIXELS];
        var markers = new ArrayList<Decoration>();
        for (int i = 0; i < typed.size(); i++) {
            var actual = nativeBodies.get(i);
            var expected = typed.get(i);
            check(Arrays.equals(actual, expected.encode()), "independently authored map update " + i);
            var decoded = decode(actual);
            check(decoded.equals(expected) && Arrays.equals(decoded.encode(), actual), "native map round trip " + i);
            for (int n = 0; n < Math.min(actual.length, 64); n++) {
                byte[] truncated = Arrays.copyOf(actual, n);
                denied(() -> decode(truncated));
            }
            denied(() -> decode(Arrays.copyOf(actual, actual.length - 1)));
            denied(() -> decode(Arrays.copyOf(actual, actual.length + 1)));
            if (i < 4) {
                decoded.patch().ifPresent(p -> p.applyTo(first));
                decoded.decorations().ifPresent(m -> { markers.clear(); markers.addAll(m); });
            }
        }
        check(first[0] == 1 && first[127] == (byte)254 && first[12 + 126 * SIDE] == (byte)255
                && first[PIXELS - 1] == 64 && first[126 + 126 * SIDE] == (byte)128 && first[126 + 127 * SIDE] == 0,
                "only patches applied at their proper row/column");
        check(markers.equals(List.of(BANNER, OFF_MAP)), "absent decoration lists did not remove existing markers");
        check(decode(nativeBodies.get(5)).decorations().orElseThrow().isEmpty(), "explicit empty list clears markers");
        byte[] mutating = {7};
        var defensive = new ColorPatch(127, 127, 1, 1, mutating);
        mutating[0] = 8;
        defensive.colors()[0] = 9;
        check(defensive.colors()[0] == 7, "patch did not retain mutable input/output backing array");
        denied(() -> decode(patch(129, 1, 0, 0).varInt(0).toByteArray()));
        denied(() -> decode(patch(1, 0, 1, 1).varInt(0).toByteArray()));
        denied(() -> decode(patch(2, 1, 127, 0).varInt(2).u8(1).u8(2).toByteArray()));
        denied(() -> decode(patch(1, 2, 0, 127).varInt(2).u8(1).u8(2).toByteArray()));
        denied(() -> decode(patch(1, 2, 1, 1).varInt(1).u8(1).toByteArray()));
        denied(() -> decode(patch(1, 1, 0, 0).varInt(-1).toByteArray()));
        denied(() -> decode(head().bool(true).varInt(Integer.MAX_VALUE).u8(0).toByteArray()));
        denied(() -> decode(head().bool(true).varInt(1).varInt(-1).i32(0).u8(0).toByteArray()));
        denied(() -> decode(head().bool(true).varInt(1).varInt(0).u8(0).u8(0).u8(0).bool(true).u8(0).u8(0).toByteArray()));
        // An unknown nonnegative registry ID is not silently remapped to a built-in.
        var raw = value(7, 0, false, Optional.of(List.of(marker(419, 127, 0, 255))), null);
        check(decode(raw.encode()).equals(raw), "raw custom decoration ID/rotation");
        System.out.println("Map: seven exact native 779 full pixel, dirty patch, timed clear and locked bodies, signed coordinates and optional labels");
    }
    private static Update value(int id, int scale, boolean locked, Optional<List<Decoration>> markers, ColorPatch patch) {
        return new Update(id, (byte)scale, locked, markers, Optional.ofNullable(patch));
    }
    private static Decoration marker(int type, int x, int y, int rotation) {
        return new Decoration(type, (byte)x, (byte)y, (byte)rotation, Optional.empty());
    }
    private static PacketWriter head() { return new PacketWriter().varInt(ID).varInt(42).u8(2).bool(false); }
    private static PacketWriter patch(int w, int h, int x, int y) { return head().bool(false).u8(w).u8(h).u8(x).u8(y); }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    @FunctionalInterface private interface Checked { void run() throws Exception; }
    private static void denied(Checked action) throws Exception {
        try { action.run(); } catch (ProtocolException rejected) { return; }
        throw new AssertionError("invalid map body accepted");
    }
}
