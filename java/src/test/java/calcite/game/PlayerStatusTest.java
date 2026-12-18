package calcite.game;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayRespawnPackets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;

public final class PlayerStatusTest {
    private static final float MAX_HEALTH = 20F;
    private static final Map<String,String> REFERENCE = reference();

    public static void main(String[] args) throws IOException {
        ticks();
        saved();
        packets();
        equal(Map.of(), REFERENCE, "all native vectors consumed");
        System.out.println("Player status: 19 native game traces, 3 status NBT projections and 6 exact upstream packet bodies.");
    }

    private static void ticks() {
        var s = status(19.5F, 10, 19.5F, 0F);
        s.tickRegeneration(20, false, true, MAX_HEALTH);
        s.tickRegeneration(20, true, false, MAX_HEALTH);
        snapshot("no_peaceful", s, 0);
        s.tickRegeneration(20, true, true, MAX_HEALTH);
        snapshot("peaceful20", s, 0);
        s.tickRegeneration(30, true, true, MAX_HEALTH);
        snapshot("peaceful30", s, 0);

        var t = status(20F, 20, .5F, 4F);
        run("exact_threshold", t, 1, 2, true);
        t.exhaust(.5F);
        run("saturation_spent", t, 1, 2, true);
        t.exhaust(4F);
        run("peaceful_food_kept", t, 1, 0, true);
        t.exhaust(4F);
        run("normal_food_spent", t, 1, 2, true);
        t.exhaust(100F);
        equal(40F, t.exhaustion(), "exhaustion capped at 40");
        run("only_one_exhaustion_step", t, 1, 2, true);

        var fast = status(10F, 20, 3.25F, 0F);
        run("fast_9", fast, 9, 2, true);
        run("fast_10", fast, 1, 2, true);
        var slow = status(fast.health(), 18, 0F, 0F);
        run("slow_79", slow, 79, 2, true);
        run("slow_80", slow, 1, 2, true);
        run("slow_disabled", slow, 80, 2, false);
        run("starve_hard", status(10F, 0, 0F, 0F), 160, 3, true);
        run("starve_easy", status(10F, 0, 0F, 0F), 80, 1, true);
        var normal = status(1F, 0, 0F, 0F);
        run("starve_normal_floor", normal, 80, 2, false);
        normal.setHealth(1.5F, MAX_HEALTH);
        run("starve_normal_above", normal, 80, 2, false);
        var eat = status(1.5F, 8, 0F, 0F);
        eat.eat(3, .6F);
        snapshot("eat", eat, 0);
        eat.addFood(-99, -10F);
        snapshot("add_clamped", eat, 0);

        var dead = status(0F, 20, 5F, 0F);
        dead.heal(10F, MAX_HEALTH);
        equal(0F, dead.health(), "dead players do not heal");
    }

    private static void saved() throws IOException {
        var ordinary = new CompoundTag(Map.ofEntries(
                Map.entry("Health", new FloatTag(30F)), Map.entry("AbsorptionAmount", new FloatTag(4F)),
                Map.entry("Air", new ShortTag((short) 200)), Map.entry("XpLevel", new IntTag(3)),
                Map.entry("XpP", new FloatTag(.5F)), Map.entry("XpTotal", new IntTag(20)),
                Map.entry("XpSeed", new IntTag(7)), Map.entry("Score", new IntTag(9)),
                Map.entry("foodLevel", new ByteTag((byte) 15)), Map.entry("foodTickTimer", new IntTag(4)),
                Map.entry("foodSaturationLevel", new DoubleTag(2.5D)), Map.entry("foodExhaustionLevel", new FloatTag(1F)),
                Map.entry("Other", new StringTag("kept"))));
        var folding = new CompoundTag(Map.of(
                "Air", new DoubleTag(-.5), "TicksFrozen", new FloatTag(2.5F), "XpLevel", new DoubleTag(-1.5),
                "XpTotal", new FloatTag(-.25F), "XpSeed", new FloatTag(-2.5F), "Score", new DoubleTag(-.5),
                "foodLevel", new FloatTag(-.5F), "foodTickTimer", new DoubleTag(-3.5),
                "foodSaturationLevel", new LongTag(1152921573326323713L)));
        var defaults = new CompoundTag(Map.of(
                "Health", new StringTag("bad"), "TicksFrozen", new IntTag(-1), "AbsorptionAmount", new FloatTag(-0F),
                "XpP", new FloatTag(-0F), "foodExhaustionLevel", new FloatTag(-0F)));
        save("ordinary", ordinary, 20F);
        save("folding", folding, 20F);
        save("defaults", defaults, 24F);
        var fresh = PlayerStatus.read(null, MAX_HEALTH);
        equal(MAX_HEALTH, fresh.health(), "fresh player starts at max health");
        equal(300, fresh.air(), "fresh air");
        equal(5F, fresh.saturation(), "fresh saturation");
        fresh.setAir(66_000);
        fresh.setFrozen(3);
        fresh.setScore(14);
        fresh.setAbsorption(7.5F);
        var back = fresh.write(defaults).children();
        equal(new ShortTag((short) 66_000), back.get("Air"), "air save narrows to short");
        equal(new IntTag(3), back.get("TicksFrozen"), "positive frozen ticks written");
        equal(new IntTag(14), back.get("Score"), "score setter");
        equal(new FloatTag(7.5F), back.get("AbsorptionAmount"), "absorption setter");
    }

    private static void packets() {
        var s = PlayerStatus.read(null, MAX_HEALTH);
        packet("fresh_health", PlayRespawnPackets.writeHealth(s.pollHealth(false).orElseThrow()));
        equal(true, s.pollHealth(false).isEmpty(), "same health is silent");
        s.addFood(0, 1F);
        equal(true, s.pollHealth(false).isEmpty(), "changing nonzero saturation alone is silent");
        packet("forced_health", PlayRespawnPackets.writeHealth(s.pollHealth(true).orElseThrow()));
        s.addFood(0, -6F);
        packet("zero_saturation", PlayRespawnPackets.writeHealth(s.pollHealth(false).orElseThrow()));
        s.setHealth(17.25F, MAX_HEALTH);
        s.addFood(-2, 1.25F);
        packet("health_and_food", PlayRespawnPackets.writeHealth(s.pollHealth(false).orElseThrow()));
        packet("fresh_xp", PlayRespawnPackets.writeExperience(s.pollExperience().orElseThrow()));
        s.setExperience(.25F, 1, 0, 40);
        equal(true, s.pollExperience().isEmpty(), "progress and level without total change are silent");
        s.setExperience(.125F, 17, 1009, 45);
        equal(45, s.xpSeed(), "xp seed tracked without a wire field");
        packet("new_xp", PlayRespawnPackets.writeExperience(s.pollExperience().orElseThrow()));
    }

    private static PlayerStatus status(float health, int food, float saturation, float exhaustion) {
        return PlayerStatus.read(new CompoundTag(Map.of(
                "Health", new FloatTag(health), "foodLevel", new IntTag(food),
                "foodSaturationLevel", new FloatTag(saturation), "foodExhaustionLevel", new FloatTag(exhaustion))), MAX_HEALTH);
    }

    private static void run(String key, PlayerStatus s, int ticks, int difficulty, boolean regenerates) {
        int count = 0;
        for (int i = 0; i < ticks; i++) if (s.tickFood(difficulty, regenerates, MAX_HEALTH)) count++;
        snapshot(key, s, count);
    }

    private static void snapshot(String key, PlayerStatus s, int count) {
        String row = unsigned(s.health()) + "\t" + s.food() + "\t" + unsigned(s.saturation()) + "\t"
                + unsigned(s.exhaustion()) + "\t" + s.foodTimer() + "\t" + count;
        equal(REFERENCE.remove("tick:" + key), row, key);
    }

    private static String unsigned(float v) { return Integer.toUnsignedString(Float.floatToRawIntBits(v)); }

    private static void save(String key, CompoundTag input, float maxHealth) throws IOException {
        var expected = NbtCodec.readNetwork(HexFormat.of().parseHex(REFERENCE.remove("saved:" + key)));
        equal(expected, PlayerStatus.read(input, maxHealth).write(input), key + " nbt fields and types");
    }

    private static void packet(String key, byte[] actual) {
        equal(REFERENCE.remove("packet:" + key), HexFormat.of().formatHex(actual), key);
    }

    private static Map<String,String> reference() {
        try (var in = PlayerStatusTest.class.getResourceAsStream("/calcite/game/player-status-native-26.4.1.tsv")) {
            var data = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
            var rows = new HashMap<String,String>();
            for (String row : data.strip().split("\\R")) {
                String[] cells = row.split("\t", 3);
                equal(null, rows.put(cells[0] + ":" + cells[1], cells[2]), "unique vector");
            }
            return rows;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void equal(Object want, Object got, String note) {
        if (!Objects.equals(want, got)) throw new AssertionError(note + ": expected " + want + ", got " + got);
    }
}
