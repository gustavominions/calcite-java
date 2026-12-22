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
import static calcite.wire.PlaySoundPackets.*;
import static calcite.wire.PlaySoundPackets.Source.*;

public final class PlaySoundPacketsTest {
    private static final int SOUND = 120, ENTITY = 119, STOP = 122;
    private static final long SEED_STEP = 0x9e3779b97f4a7c15L;
    private static final long FIRST = 0xe220a8397b1dcdafL, SECOND = 0x6e789e6aa1b965f4L,
            THIRD = 0x06c45d188009454fL, FOURTH = 0xf88bb8a8724c81ecL;
    private static final String BELL = "fixture:bell";

    static List<Packet> fixture() {
        var packets = new ArrayList<Packet>(List.of(
                new At(new Registered(791), BLOCKS, Position.fromBlocks(-1.24,64.99,-0.11), 0.75f, 1.25f, FIRST),
                new FromEntity(new Registered(942), PLAYERS, 300, 1, .5f, SECOND),
                new At(direct("fixture:room/soft", null), AMBIENT, Position.fromBlocks(-29.031,0,-70.99), 1.5f, 1, 123456789),
                new At(direct(BELL, 24.5f), RECORDS, Position.fromBlocks(300000000.25,.25,-300000000.25), 2, .125f, -1),
                new FromEntity(direct("fixture:horn", 0f), VOICE, 16384, 0, 1, THIRD),
                new FromEntity(direct("fixture:song", null), UI, 0, 1, 0, FOURTH),
                stop(null, null), stop(MUSIC, null), stop(null, BELL), stop(PLAYERS, "minecraft:entity.player.levelup")));
        for (var s : Source.values()) packets.add(stop(s, null));
        return List.copyOf(packets);
    }

    public static void main(String[] args) throws Exception {
        var typed = fixture();
        if (args.length == 2 && args[0].equals("--emit")) {
            try (var out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                for (var packet : typed) {
                    byte[] data = packet.encode(); out.writeInt(data.length); out.write(data);
                }
            }
            return;
        }
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlaySoundPacketsTest.class
                .getResourceAsStream("/wire/sound-wire-779.hex")), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size() == 21 && typed.size() == 21, "native sound count");
        for (int i = 0; i < typed.size(); i++) {
            var expected = typed.get(i);
            var bytes = nativeBodies.get(i);
            exact(bytes, expected.encode(), "independent Play sound body " + i);
            check(decode(bytes).equals(expected), "decoded sound fields " + i);
            exact(decode(bytes).encode(), bytes, "native sound round trip " + i);
            for (int k = 0; k < bytes.length; k++) {
                byte[] prefix = Arrays.copyOf(bytes, k);
                refuse(() -> decode(prefix));
            }
            refuse(() -> decode(Arrays.copyOf(bytes, bytes.length + 1)));
        }
        check(Position.fromBlocks(-1.24, 64.99, -.11).equals(new Position(-9, 519, 0)), "truncate, not floor");
        check(Position.fromBlocks(300000000.25, .25, -300000000.25).equals(new Position(Integer.MAX_VALUE, 2, Integer.MIN_VALUE)),
                "exact saturated eighths");
        check(Position.fromBlocks(Double.POSITIVE_INFINITY, Double.NaN, Double.NEGATIVE_INFINITY)
                .equals(new Position(Integer.MAX_VALUE, 0, Integer.MIN_VALUE)), "double-to-integer semantics");
        check(FIRST == mix(SEED_STEP) && SECOND == mix(SEED_STEP * 2) && THIRD == mix(SEED_STEP * 3)
                && FOURTH == mix(SEED_STEP * 4), "expected Stafford variants");
        var raw = new FromEntity(direct("fixture:raw", Float.intBitsToFloat(0x7fc1a2b3)), UI, 1,
                Float.intBitsToFloat(0x7fc42a77), -0.0f, Long.MIN_VALUE);
        var rd = (FromEntity)decode(raw.encode());
        check(Float.floatToRawIntBits(rd.volume()) == 0x7fc42a77 && Float.floatToRawIntBits(rd.pitch()) == 0x80000000
                && Float.floatToRawIntBits(((Direct)rd.holder()).fixedRange().orElseThrow()) == 0x7fc1a2b3,
                "raw float bits preserved; no business clamping");
        var edge = new FromEntity(new Registered(Integer.MAX_VALUE-1), MASTER, 1, 1, 1, 0);
        check(decode(edge.encode()).equals(edge), "last positive wire discriminator retains original registry ID");
        check(decode(stop(null, "bell").encode()).equals(stop(null, "minecraft:bell")), "identifier normalization");
        String pathError = "Non [a-z0-9/._-] character in path of location: minecraft:A";
        PlayScoreboardPacketsTest.denied(pathError, () -> stop(null, "minecraft:A").encode());
        PlayScoreboardPacketsTest.denied(pathError, () -> decode(new PacketWriter().varInt(STOP).u8(2).string("minecraft:A",32).toByteArray()));
        PlayScoreboardPacketsTest.denied(pathError, () -> decode(new PacketWriter().varInt(ENTITY).varInt(0).string("minecraft:A",32).bool(false).toByteArray()));
        PlayScoreboardPacketsTest.denied(pathError, () -> new FromEntity(direct("minecraft:A",null), UI,1,1,1,0).encode());
        PlayScoreboardPacketsTest.denied("Non [a-z0-9_.-] character in namespace of identifier: ..:x",
                () -> stop(null, "..:x").encode());
        PlayScoreboardPacketsTest.denied("Non [a-z0-9/._-] character in path of location: minecraft:\\n\\uD83D\\uDE00",
                () -> stop(null, "\n😀").encode());
        refuse(() -> decode(new PacketWriter().varInt(SOUND).varInt(-1).toByteArray()));
        refuse(() -> decode(new PacketWriter().varInt(ENTITY).varInt(1).varInt(11).toByteArray()));
        refuse(() -> decode(new PacketWriter().varInt(STOP).u8(4).toByteArray()));
        for (int ordinal : new int[]{-1, 11})
            PlayScoreboardPacketsTest.denied("Index " + ordinal + " out of bounds for length 11",
                    () -> decode(new PacketWriter().varInt(STOP).u8(1).varInt(ordinal).toByteArray()));

        refuse(() -> decode(new PacketWriter().varInt(STOP).u8(2).string("bad:Name", 32).toByteArray()));
        System.out.println("Sound: 21 exact pinned Calx bodies, registry/direct refs, eighth-block truncation/saturation, all sources and stop flags");
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
    private static Direct direct(String name, Float range) { return new Direct(name, Optional.ofNullable(range)); }
    private static Stop stop(Source src, String name) { return new Stop(Optional.ofNullable(src), Optional.ofNullable(name)); }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static void exact(byte[] a, byte[] b, String why) {
        check(Arrays.equals(a,b), why + ": " + HexFormat.of().formatHex(a) + " != " + HexFormat.of().formatHex(b));
    }
    @FunctionalInterface private interface Checked { void run() throws IOException; }
    private static void refuse(Checked action) throws IOException {
        try { action.run(); } catch (ProtocolException bad) { return; }
        throw new AssertionError("malformed sound body accepted");
    }
}
