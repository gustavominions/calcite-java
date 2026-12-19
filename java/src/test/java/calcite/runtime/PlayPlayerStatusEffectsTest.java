package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityMetadata.Decimal;
import calcite.wire.PlayEntityMetadata.EntityEffectParticles;
import calcite.wire.PlayEntityMetadata.Field;
import calcite.wire.PlayEntityMetadata.Flag;
import calcite.wire.PlayRespawnPackets.Health;
import calcite.wire.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public final class PlayPlayerStatusEffectsTest {
    public static void main(String[] args) throws Exception {
        var source = saved(10F, 0);
        var state = new PlayPlayerStatus.Vitals(source, false, true);
        equal(50, state.effects().active().getFirst().duration());
        equal(List.of("minecraft:kept_shade"), state.effects().post());
        checkSaved(state.saved(source), 10F, 50, 100);

        var rate = new TickRate();
        rate.setFrozen(true);
        rate.tick();
        equal(false, rate.runs());
        equal(List.of(), state.tickPlayer().effects());
        checkSaved(state.saved(source), 11F, 49, 99);
        rate.setFrozen(false);
        rate.tick();
        equal(true, rate.runs());
        equal(List.of(), state.tickPlayer().effects());
        var snapshot = state.saved(source);
        checkSaved(snapshot, 11F, 48, 98);
        equal(48, new PlayPlayerStatus.Vitals(snapshot, false, true).effects().active().getFirst().duration());

        // Native base effects run before FoodData. At full health, FoodData neither heals nor spends exhaustion.
        var hungry = saved(19F, 9);
        var plain = new PlayPlayerStatus.Vitals(hungry, true, false);
        equal(List.of(), plain.tickPlayer().effects());
        var plainSaved = plain.saved(hungry);
        checkSaved(plainSaved, 19F + 5F / 6F, 50, 100);
        equal(new FloatTag(5F), plainSaved.children().get("foodExhaustionLevel"));
        equal(new IntTag(0), plainSaved.children().get("foodTickTimer"));
        var buffed = new PlayPlayerStatus.Vitals(hungry, true, true);
        var healed = buffed.tickPlayer();
        equal(List.of(), healed.effects());
        equal(Optional.of(new Health(20F, 20, 5F)), healed.health());
        var buffedSaved = buffed.saved(hungry);
        checkSaved(buffedSaved, 20F, 49, 99);
        equal(new FloatTag(0F), buffedSaved.children().get("foodExhaustionLevel"));
        equal(new IntTag(0), buffedSaved.children().get("foodTickTimer"));

        var record = ((ListTag) source.children().get("active_effects")).elements().getFirst();
        rejects(source, "active_effects", new ListTag(10, List.of(record, record)));
        rejects(source, "active_effects", new ListTag(8, List.of(new StringTag("regeneration"))));
        rejects(source, "active_effects", new ListTag(10, List.of(new CompoundTag(Map.of(
                "id", new StringTag("minecraft:regeneration"), "duration", new IntTag(-1),
                "show_icon", new ByteTag((byte) 1))))));
        rejects(source, "post_effects", new ListTag(8, List.of(new StringTag("Invalid ID"))));
        rejects(source, "post_effects", new ListTag(10, List.of()));
        rejects(source, "attributes", new CompoundTag(Map.of()));
        rejects(source, "Health", new FloatTag(21F));
        trackerBeforePlayerTick();
        ownerTurnEffectNotices();
        System.out.println("Player vitals: shared health, exact effect notices, separate tracker phase, no world admission.");
    }

    private static void trackerBeforePlayerTick() throws Exception {
        var duration = 601;
        var ambient = new Field(11, new Flag(true));
        var color = new Field(10, new EntityEffectParticles(OptionalInt.of(0x26cd5cab)));
        var clear = new Field(10, new EntityEffectParticles(OptionalInt.empty()));
        var source = withEffect(saved(19F, 9), duration);
        var player = new PlayPlayerStatus.Vitals(source, true, true);
        equal(duration, player.effects().active().getFirst().duration());
        equal(List.of(tracked(19F), color, ambient), player.takeTrackedMetadata());

        var refresh = player.tickPlayer();
        equal(2, refresh.effects().size());
        var updated = (PlayerEffects.Updated<Void>) refresh.effects().getFirst();
        equal(600, updated.effect().now().duration());
        equal(true, refresh.effects().getLast() instanceof PlayerEffects.Changed<Void>);
        equal(Optional.of(new Health(19F + 5F / 6F, 20, 5F)), refresh.health());
        equal(true, refresh.experience().isPresent());

        // Only the following tracker pass consumes the pending refresh; the colour is unchanged.
        equal(List.of(tracked(19F + 5F / 6F), color), player.takeTrackedMetadata());
        var regular = player.tickPlayer();
        equal(List.of(), regular.effects());
        equal(Optional.of(new Health(20F, 20, 4F)), regular.health());
        equal(Optional.empty(), regular.experience());
        equal(599, player.effects().active().getFirst().duration());
        equal(List.of(tracked(20F)), player.takeTrackedMetadata());
        equal(600, updated.effect().now().duration());
        var quiet = player.tickPlayer();
        equal(List.of(), quiet.effects());
        equal(Optional.empty(), quiet.health());
        equal(598, player.effects().active().getFirst().duration());
        equal(List.of(), player.takeTrackedMetadata());

        var expiring = new PlayPlayerStatus.Vitals(withEffect(saved(10F, 0), 1), false, true);
        equal(List.of(tracked(10F), color, ambient), expiring.takeTrackedMetadata());
        var expired = expiring.tickPlayer();
        equal(true, expired.effects().getFirst() instanceof PlayerEffects.Removed<Void>);
        equal(true, expired.effects().getLast() instanceof PlayerEffects.Changed<Void>);
        // Two player turns without an eligible tracker leave the clear pending.
        expiring.tickPlayer();
        expiring.tickPlayer();
        equal(List.of(clear), expiring.takeTrackedMetadata());
        equal(List.of(), expiring.takeTrackedMetadata());
    }

    private static Field tracked(float health) { return new Field(9, new Decimal(health)); }

    private static void ownerTurnEffectNotices() throws Exception {
        var source = withEffect(saved(19F, 9), 601);
        var state = new PlayPlayerStatus.Vitals(source, true, true);
        state.takeTrackedMetadata();
        var notices = new ArrayList<String>();
        notices.add("refresh");
        state.sendPlayerTurn(300, body -> notices.add(hex(body)), changed -> {
            equal(null, changed.source());
            equal(600, changed.effects().getFirst().now().duration());
            var duringNotice = state.saved(source).children();
            equal(new FloatTag(19F), duringNotice.get("Health"));
            equal(new IntTag(9), duringNotice.get("foodTickTimer"));
            notices.add("effects_changed");
        });
        equal(List.of(tracked(19F + 5F / 6F), new Field(10,
                new EntityEffectParticles(OptionalInt.of(0x26cd5cab)))), state.takeTrackedMetadata());

        var expiredSave = withEffect(saved(10F, 0), 1);
        var expired = new PlayPlayerStatus.Vitals(expiredSave, false, true);
        expired.takeTrackedMetadata();
        notices.add("expiry");
        expired.sendPlayerTurn(300, body -> notices.add(hex(body)), changed -> {
            equal(List.of(), changed.effects());
            equal(false, expired.saved(expiredSave).children().containsKey("active_effects"));
            notices.add("effects_changed");
        });
        int afterExpiry = notices.size();
        expired.sendPlayerTurn(300, body -> notices.add(hex(body)), changed -> notices.add("unexpected effect notice"));
        equal(afterExpiry, notices.size());
        equal(List.of(new Field(10, new EntityEffectParticles(OptionalInt.empty()))), expired.takeTrackedMetadata());

        // Hidden promotion and the 600-tick refresh are distinct, ordered native notices.
        var promoted = new PlayPlayerStatus.Vitals(withEffect(saved(10F, 0), 1,
                List.of(new MobEffects.Details(601, 0, false, false, true))), false, true);
        notices.add("promotion");
        promoted.sendPlayerTurn(300, body -> notices.add(hex(body)), changed -> {
            equal(List.of(), changed.effects().getFirst().hidden());
            equal(600, changed.effects().getFirst().now().duration());
            notices.add("effects_changed");
        });
        try (var nativeNotices = PlayPlayerStatusEffectsTest.class.getResourceAsStream("/calcite/wire/prepared-regen-notices-calcite.txt")) {
            if (nativeNotices == null) throw new AssertionError("missing pinned regeneration fixture");
            equal(new String(nativeNotices.readAllBytes(), StandardCharsets.UTF_8), String.join("\n", notices) + "\n");
        }
    }

    private static String hex(byte[] body) { return HexFormat.of().formatHex(body); }

    private static CompoundTag withEffect(CompoundTag original, int duration) {
        return withEffect(original, duration, List.of());
    }

    private static CompoundTag withEffect(CompoundTag original, int duration, List<MobEffects.Details> hidden) {
        var fields = new LinkedHashMap<>(original.children());
        var regen = new MobEffects.Active(MobEffects.Kind.REGENERATION,
                new MobEffects.Details(duration, 1, true, true, true), hidden);
        fields.put("active_effects", new ListTag(10, List.of(regen.saved())));
        return new CompoundTag(fields);
    }

    private static CompoundTag saved(float health, int foodTimer) {
        var regen = new MobEffects.Active(MobEffects.Kind.REGENERATION,
                new MobEffects.Details(50, 1), List.of(new MobEffects.Details(100, 0)));
        return new CompoundTag(Map.of("Health", new FloatTag(health), "foodTickTimer", new IntTag(foodTimer),
                "active_effects", new ListTag(10, List.of(regen.saved())),
                "post_effects", new ListTag(8, List.of(new StringTag("minecraft:kept_shade"))),
                "XpLevel", new IntTag(7), "fixture", new StringTag("retained")));
    }

    private static void checkSaved(CompoundTag state, float hp, int duration, int hidden) {
        equal(new FloatTag(hp), state.children().get("Health"));
        equal(new IntTag(7), state.children().get("XpLevel"));
        equal(new StringTag("retained"), state.children().get("fixture"));
        var effect = PlayerEffects.read(state).effects().getFirst();
        equal(duration, effect.now().duration());
        equal(hidden, effect.hidden().getFirst().duration());
    }

    private static void rejects(CompoundTag source, String key, Tag value) throws Exception {
        var fields = new LinkedHashMap<>(source.children());
        fields.put(key, value);
        try {
            new PlayPlayerStatus.Vitals(new CompoundTag(fields), true, true);
            throw new AssertionError("accepted unsupported " + key + ": " + value);
        } catch (ProtocolException expected) {
            // A typed opt-in must not discard or coerce an unsupported saved effect.
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
