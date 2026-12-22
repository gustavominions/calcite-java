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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PlayScoreboardPackets.*;

public final class PlayScoreboardPacketsTest {
    static final int OBJECTIVE = 0x6d, DISPLAY = 0x65, RESET = 0x51, SCORE = 0x71, TEAM = 0x70;
    static final String NAME = "gate";
    private static final Optional<NumberFormat> BLANK = Optional.of(Blank.INSTANCE);
    private static final Optional<NumberFormat> STYLED = Optional.of(new Styled(new NbtCodec.CompoundTag(Map.of("color", text("gold")))));
    private static final Optional<NumberFormat> FIXED = Optional.of(new Fixed(text("∞")));
    private static final Optional<NbtCodec.Tag> LABEL = Optional.of(text("Alicé 🧭"));

    static List<Packet> fixture() {
        return List.of(
                new SetObjective(NAME, new Add(view(Render.INTEGER, Optional.empty()))),
                new SetDisplayObjective(DisplaySlot.SIDEBAR, Optional.of(NAME)),
                score("Alice", -42, Optional.empty(), Optional.empty()),
                new SetDisplayObjective(DisplaySlot.TEAM_WHITE, Optional.of(NAME)),
                update(Optional.empty()), update(BLANK), update(STYLED), update(FIXED), update(Optional.empty()),
                score("Alice", -42, LABEL, Optional.empty()), score("Alice", -42, LABEL, FIXED),
                score("Bob", Integer.MIN_VALUE, Optional.empty(), Optional.empty()),
                score("Bob", Integer.MIN_VALUE, Optional.empty(), BLANK),
                score("Charlie", Integer.MAX_VALUE, Optional.empty(), Optional.empty()),
                score("Charlie", Integer.MAX_VALUE, Optional.empty(), STYLED),
                new ResetScore("Alice", Optional.of(NAME)), new ResetScore("Alice", Optional.empty()),
                new SetDisplayObjective(DisplaySlot.TEAM_WHITE, Optional.empty()),
                new SetObjective(NAME, Remove.INSTANCE));
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--emit")) {
            emit(Path.of(args[1])); return;
        }
        var nativeBodies = nativeBodies();
        var expected = fixture();
        check(nativeBodies.size() == 25 && expected.size() == 19, "native fixture size");
        for (int i = 0; i < expected.size(); i++) {
            var body = nativeBodies.get(i);
            exact(expected.get(i).encode(), body, "native scoreboard body " + i);
            var decoded = decode(body);
            check(expected.get(i).equals(decoded), "decoded native scoreboard body " + i);
            exact(decoded.encode(), body, "round-trip scoreboard body " + i);
            rejectPrefixAndTail(body, PlayScoreboardPackets::decode);
        }
        for (var slot : DisplaySlot.values()) {
            var display = new SetDisplayObjective(slot, Optional.empty());
            exact(display.encode(), new byte[]{DISPLAY, (byte)slot.ordinal(), 0}, "slot " + slot);
            check(decode(display.encode()).equals(display), "slot mapping " + slot);
        }
        // The reset optional is not an empty-name sentinel.
        var namedEmpty = new ResetScore("x", Optional.of(""));
        check(decode(namedEmpty.encode()).equals(namedEmpty), "present empty reset name");
        denied(() -> decode(new PacketWriter().varInt(DISPLAY).varInt(19).string("", 32).toByteArray()));
        denied(() -> decode(head(OBJECTIVE).u8(3).toByteArray()));
        denied(() -> decode(head(OBJECTIVE).u8(0).u8(0).varInt(0).bool(false).toByteArray()));
        for (int ordinal : new int[]{-1, 2})
            denied("Index " + ordinal + " out of bounds for length 2",
                    () -> decode(head(OBJECTIVE).u8(0).raw(NbtCodec.writeNetwork(text("x"))).varInt(ordinal).bool(false).toByteArray()));
        denied(() -> decode(scoreTail().varInt(3).toByteArray()));
        denied(() -> decode(scoreTail().varInt(1).raw(NbtCodec.writeNetwork(text("not-style"))).toByteArray()));
        denied(() -> decode(scoreTail().varInt(2).raw(NbtCodec.writeNetwork(new NbtCodec.IntTag(1))).toByteArray()));
        denied(() -> decode(new byte[PlayPacketSupport.MAX_PAYLOAD + 1]));
        denied(() -> decode(nativeBodies.getLast()));
        System.out.println("Scoreboard: 19 exact Calcite 779 objective, display, set and reset bodies, all number formats and display slots");
    }

    private static void emit(Path path) throws IOException {
        var bodies = new ArrayList<byte[]>();
        for (var p : fixture()) bodies.add(p.encode());
        for (var team : PlayTeamPacketsTest.fixture()) bodies.add(team.encode());
        for (var slot : DisplaySlot.values()) bodies.add(new SetDisplayObjective(slot, Optional.empty()).encode());
        for (var team : PlayTeamPacketsTest.colors()) bodies.add(team.encode());
        try (var out = new DataOutputStream(Files.newOutputStream(path))) {
            for (byte[] b : bodies) { out.writeInt(b.length); out.write(b); }
        }
    }

    static List<byte[]> nativeBodies() throws IOException {
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayScoreboardPacketsTest.class
                .getResourceAsStream("/wire/scoreboard-team-779.hex")), StandardCharsets.US_ASCII))) {
            return r.lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    static NbtCodec.StringTag text(String s) { return new NbtCodec.StringTag(s); }
    private static ObjectiveView view(Render r, Optional<NumberFormat> f) { return new ObjectiveView(text("Trials"), r, f); }
    private static SetObjective update(Optional<NumberFormat> f) { return new SetObjective(NAME, new Update(view(Render.HEARTS, f))); }
    private static SetScore score(String holder, int score, Optional<NbtCodec.Tag> name, Optional<NumberFormat> f) {
        return new SetScore(holder, NAME, score, name, f);
    }
    private static PacketWriter head(int id) { return new PacketWriter().varInt(id).string("t", 32); }
    private static PacketWriter scoreTail() { return head(SCORE).string(NAME, 32).varInt(1).bool(false).bool(true); }
    @FunctionalInterface interface Decoder { Object decode(byte[] body) throws Exception; }
    static void rejectPrefixAndTail(byte[] body, Decoder decoder) throws Exception {
        for (int i = 0; i < body.length; i++) {
            var prefix = Arrays.copyOf(body, i);
            denied(() -> decoder.decode(prefix));
        }
        denied(() -> decoder.decode(Arrays.copyOf(body, body.length + 1)));
    }
    static void exact(byte[] a, byte[] b, String context) {
        if (!Arrays.equals(a, b)) throw new AssertionError(context + ": " + HexFormat.of().formatHex(a)
                + " != " + HexFormat.of().formatHex(b));
    }
    static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    @FunctionalInterface interface Checked { void run() throws Exception; }
    static void denied(String expected, Checked work) throws Exception {
        try { work.run(); } catch (ProtocolException refused) {
            check(expected.equals(refused.getMessage()), expected + " != " + refused.getMessage());
            return;
        }
        throw new AssertionError("expected " + expected);
    }
    static void denied(Checked work) throws Exception {
        try { work.run(); } catch (ProtocolException refused) { return; }
        throw new AssertionError("malformed scoreboard packet accepted");
    }
}
