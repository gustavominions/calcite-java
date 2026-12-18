package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
        equal(List.of(), state.tickPlayer());
        checkSaved(state.saved(source), 11F, 49, 99);
        rate.setFrozen(false);
        rate.tick();
        equal(true, rate.runs());
        equal(List.of(), state.tickPlayer());
        var snapshot = state.saved(source);
        checkSaved(snapshot, 11F, 48, 98);
        equal(48, new PlayPlayerStatus.Vitals(snapshot, false, true).effects().active().getFirst().duration());

        // Native base effects run before FoodData. At full health, FoodData neither heals nor spends exhaustion.
        var hungry = saved(19F, 9);
        var plain = new PlayPlayerStatus.Vitals(hungry, true, false);
        equal(List.of(), plain.tickPlayer());
        var plainSaved = plain.saved(hungry);
        checkSaved(plainSaved, 19F + 5F / 6F, 50, 100);
        equal(new FloatTag(5F), plainSaved.children().get("foodExhaustionLevel"));
        equal(new IntTag(0), plainSaved.children().get("foodTickTimer"));
        var buffed = new PlayPlayerStatus.Vitals(hungry, true, true);
        equal(List.of(), buffed.tickPlayer());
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
        System.out.println("Player vitals: one health for base effect and food, one saved chain, no world admission.");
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
