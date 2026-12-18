package calcite.wire;

import calcite.world.BlockPos;
import static calcite.wire.PlayJoinPackets.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class PlayJoinPacketsTest {
    static Prefix fixture() {
        var levels = List.of("minecraft:overworld", "minecraft:the_nether");
        var death = new GlobalPos(levels.get(1), new BlockPos(-12, -65, 23));
        var spawn = new SpawnInfo(0, levels.get(0), GameMode.CREATIVE, Optional.of(GameMode.SPECTATOR),
                true, Optional.of(death), 300, 63);
        var login = new Login(0x01020304, false, levels, 250, 12, 8, false, true, false, spawn, true, true);
        return new Prefix(login, new DifficultyChange(Difficulty.HARD, true), Abilities.of(GameMode.CREATIVE), 6);
    }
    static List<byte[]> oracle() throws Exception {
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayJoinPacketsTest.class.getResourceAsStream("/wire/play-prefix-779.hex")), StandardCharsets.US_ASCII))) {
            return reader.lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    public static void main(String[] args) throws Exception {
        Prefix prefix = fixture();
        var actual = prefix.encode();
        var oracle = oracle();
        check(oracle.size() == 4, "native packet count");
        for (int i = 0; i < 4; i++) check(Arrays.equals(actual.get(i), oracle.get(i)), "differs from native Calx " + i);
        check(readLogin(oracle.get(0)).equals(prefix.login()), "all login fields");
        check(readDifficulty(oracle.get(1)).equals(prefix.difficulty()), "difficulty");
        check(readAbilities(oracle.get(2)).equals(prefix.abilities()), "abilities");
        check(readHeldSlot(oracle.get(3)) == 6, "slot");
        for (int i = 0; i < actual.size(); i++) {
            byte[] full = oracle.get(i); int index = i;
            for (int len=0; len < full.length; len++) {
                byte[] shortPacket = Arrays.copyOf(full, len);
                rejects(() -> read(index, shortPacket));
            }
            rejects(() -> read(index, Arrays.copyOf(full, full.length + 1)));
            rejects(() -> read(index, oracle.get((index + 1) % 4)));
        }
        // For 779, mode and previous mode are both VarInts. Missing last-death has no position payload.
        var spawn = new SpawnInfo(0, "minecraft:overworld", GameMode.SURVIVAL, Optional.empty(), false,
                Optional.empty(), 0, -64);
        var login = new Login(1, false, List.of(), 0, 0, 0, true, false, true, spawn, false, false);
        check(readLogin(writeLogin(login)).equals(login), "missing optionals and signed sea-level");
        check(readDifficulty(new byte[]{11, (byte)255, (byte)255, (byte)255, (byte)255, 15, 0})
                .equals(new DifficultyChange(Difficulty.HARD, false)), "difficulty wraps negatives");
        check(Abilities.of(GameMode.SPECTATOR).flying() && !Abilities.of(GameMode.SURVIVAL).mayFly(), "mode defaults");
        rejects(() -> readLogin(new byte[]{51,0,0,0,0,0,(byte)129,(byte)128,4}));
        rejects(() -> ConfigurationPackets.id("..:world"));
        rejects(() -> ConfigurationPackets.id("Bad:world"));
        check(ConfigurationPackets.id(":region/ok").equals("minecraft:region/ok"), "default namespace");
        System.out.println("PlayJoinPacketsTest: all 4 pinned native frames, optionals, IDs, truncation, trailing and limits passed");
    }
    private static Object read(int i, byte[] bytes) throws Exception {
        return switch (i) { case 0 -> readLogin(bytes); case 1 -> readDifficulty(bytes);
            case 2 -> readAbilities(bytes); case 3 -> readHeldSlot(bytes); default -> throw new AssertionError(); };
    }
    @FunctionalInterface private interface Case { void run() throws Exception; }
    private static void rejects(Case f) throws Exception {
        try { f.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError("expected ProtocolException");
    }
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
