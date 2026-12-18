package calcite.game;

import calcite.game.PreparedRegeneration.Pass;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PreparedRegenerationTest {
    public static void main(String[] args) throws IOException {
        var source = new CompoundTag(Map.of("Health", new FloatTag(10), "XpLevel", new IntTag(7),
                "post_effects", new ListTag(8, List.of(new StringTag("kept_shade"))),
                "active_effects", new ListTag(10, List.of(new CompoundTag(Map.of(
                        "id", new StringTag("minecraft:regeneration"), "amplifier", new ByteTag((byte) 1),
                        "duration", new IntTag(50), "show_icon", new ByteTag((byte) 1),
                        "hidden_effect", new CompoundTag(Map.of("duration", new IntTag(100),
                                "show_icon", new ByteTag((byte) 1)))))))));
        var lines = new ArrayList<String>();
        var player = PreparedRegeneration.read(roundTrip(source));
        lines.add(row("saved", player, source));
        equal(List.of(), player.tick(Pass.NO_PLAYER_TICK));
        lines.add(row("no-player-tick", player, source));
        equal(List.of(), player.tick(Pass.NORMAL));
        lines.add(row("normal", player, source));
        equal(List.of(), player.tick(Pass.WORLD_FROZEN));
        lines.add(row("world-frozen", player, source));

        var saved = roundTrip(player.saved(source));
        equal(new IntTag(7), saved.children().get("XpLevel"));
        equal(new FloatTag(11), saved.children().get("Health"));
        var resumed = PreparedRegeneration.read(saved);
        lines.add(row("restored", resumed, saved));
        for (int i = 0; i < 47; i++) equal(List.of(), resumed.tick(Pass.NORMAL));
        var promotion = resumed.tick(Pass.NORMAL);
        equal(2, promotion.size());
        equal(true, promotion.getFirst() instanceof PlayerEffects.Updated<Void>);
        equal(true, promotion.getLast() instanceof PlayerEffects.Changed<Void>);
        lines.add(row("promoted", resumed, saved));
        equal(List.of(), resumed.tick(Pass.WORLD_FROZEN));
        lines.add(row("heals", resumed, saved));
        for (int i = 0; i < 48; i++) equal(List.of(), resumed.tick(Pass.NORMAL));
        var removal = resumed.tick(Pass.NORMAL);
        equal(List.of(new PlayerEffects.Removed<>(MobEffects.Kind.REGENERATION),
                new PlayerEffects.Changed<>(List.of(), null)), removal);
        lines.add(row("expired", resumed, saved));
        var after = roundTrip(resumed.saved(saved));
        equal(false, after.children().containsKey("active_effects"));
        equal(List.of(), PreparedRegeneration.read(after).presentation().active());

        try (var fixture = PreparedRegenerationTest.class.getResourceAsStream("/calcite/game/prepared-regeneration-calcite.tsv")) {
            if (fixture == null) throw new IOException("missing regeneration lifecycle fixture");
            equal(new String(fixture.readAllBytes(), StandardCharsets.UTF_8), String.join("\n", lines) + "\n");
        }
        var unsupported = new LinkedHashMap<>(source.children());
        unsupported.put("active_effects", new ListTag(10, List.of(new CompoundTag(Map.of(
                "id", new StringTag("minecraft:poison"), "duration", new IntTag(60))))));
        try {
            PreparedRegeneration.read(new CompoundTag(unsupported));
            throw new AssertionError("poison would need the actual damage owner");
        } catch (IllegalArgumentException expected) {
            System.out.println("Prepared regeneration: 8 exact Calx rows, including player ticks while the world clock is frozen.");
        }
    }

    private static CompoundTag roundTrip(CompoundTag value) throws IOException {
        return (CompoundTag) NbtCodec.readNamed(NbtCodec.writeNamed(new Named("", value)), NbtCodec.DEFAULT_LIMITS).tag();
    }

    private static String row(String label, PreparedRegeneration player, CompoundTag source) throws ProtocolException {
        var shown = player.presentation();
        equal(List.of("minecraft:kept_shade"), shown.post());
        var stored = PlayerEffects.read(player.saved(source)).effects();
        equal(stored.size(), shown.active().size());
        var active = shown.active().isEmpty() ? null : shown.active().getFirst();
        var hidden = stored.isEmpty() ? List.<MobEffects.Details>of() : stored.getFirst().hidden();
        return label + "\t" + player.health() + "\t" + (active == null ? -1 : active.amplifier())
                + "\t" + (active == null ? -1 : active.duration()) + "\t" + (hidden.isEmpty() ? -1 : hidden.getFirst().duration());
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
