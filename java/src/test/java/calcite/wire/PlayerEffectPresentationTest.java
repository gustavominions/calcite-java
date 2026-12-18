package calcite.wire;

import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PlayerEffectPresentationTest {
    public static void main(String[] args) throws ProtocolException {
        regenerationWithHiddenState();
        invisibilityAndGlowing();
        postIds();
        System.out.println("Saved player effect presentation: nonempty native snapshots with no owner changes.");
    }

    private static void regenerationWithHiddenState() throws ProtocolException {
        // The persisted MobEffectInstance in pinned src/test/effects.calx (saved/read round trip).
        var hidden = new CompoundTag(Map.of("duration", new IntTag(100), "show_icon", new ByteTag((byte) 1)));
        var regeneration = new CompoundTag(Map.of("id", new StringTag("minecraft:regeneration"),
                "amplifier", new ByteTag((byte) 1), "duration", new IntTag(50), "show_icon", new ByteTag((byte) 1),
                "hidden_effect", hidden));
        var effects = PlayerEffects.read(saved(regeneration));

        var shaders = new ArrayList<>(List.of("minecraft:kept_shade"));
        var snapshot = PlayerEffectPresentation.capture(effects, shaders, false, false);
        shaders.clear();
        equal(List.of(new PlayPreChunkJoin.ActiveEffect(9, 1, 50, false, true, true)), snapshot.active());
        equal(6, initialFlags(snapshot.active().getFirst()));
        equal(List.of("minecraft:kept_shade"), snapshot.post());
        equal(List.of(new MobEffects.Details(100, 0)), effects.effects().getFirst().hidden());
        equal(50, effects.effects().getFirst().now().duration());
        equal(true, effects.dirty());
        equal(0L, effects.modCount());
    }

    private static void invisibilityAndGlowing() throws ProtocolException {
        // The two restored effects in pinned plugin_entity_before_effect_sync, before tracker sync.
        var invisible = simple("invisibility", 100);
        var glowing = simple("glowing", 100);
        var effects = PlayerEffects.read(saved(invisible, glowing));
        var snapshot = PlayerEffectPresentation.capture(effects, List.of(), false, false);
        equal(List.of(new PlayPreChunkJoin.ActiveEffect(13, 0, 100, false, true, true),
                new PlayPreChunkJoin.ActiveEffect(23, 0, 100, false, true, true)), snapshot.active());
        equal(0x60, snapshot.appearance().metadataEffectBits());
        equal(0x30, snapshot.appearance().pluginAbiEffectBits());
        equal(false, snapshot.appearance().ambient());
        equal(List.of(MobEffects.Kind.INVISIBILITY.particle(false), MobEffects.Kind.GLOWING.particle(false)),
                snapshot.appearance().particles());

        var latest = PlayerEffects.read(saved(invisible, glowing, simple("invisibility", -1)));
        var noTimerChange = PlayerEffectPresentation.capture(latest, List.of(), true, false);
        equal(List.of(new PlayPreChunkJoin.ActiveEffect(13, 0, -1, false, true, true),
                new PlayPreChunkJoin.ActiveEffect(23, 0, 100, false, true, true)), noTimerChange.active());
        equal(List.of(), noTimerChange.appearance().particles());
        equal(null, noTimerChange.appearance().ambient());
        var savedGlow = PlayerEffectPresentation.capture(PlayerEffects.read(saved()), List.of(), false, true);
        equal(0x40, savedGlow.appearance().metadataEffectBits());
        equal(0x20, savedGlow.appearance().pluginAbiEffectBits());
    }

    private static void postIds() throws ProtocolException {
        var saved = new ListTag(8, List.of(new StringTag("kept_shade"), new StringTag("pack:shaders/night"),
                new StringTag(":kept_shade")));
        equal(List.of("minecraft:kept_shade", "pack:shaders/night", "minecraft:kept_shade"),
                PlayerEffectPresentation.readSavedPostIds(saved));
        equal(List.of(), PlayerEffectPresentation.readSavedPostIds(
                new ListTag(8, List.of(new StringTag("kept_shade"), new StringTag("BAD")))));
        equal(List.of(), PlayerEffectPresentation.readSavedPostIds(new IntTag(5)));
        try {
            PlayerEffectPresentation.capture(PlayerEffects.read(saved(simple("regeneration", 50))),
                    List.of("kept_shade", "BAD"), false, false);
        } catch (ProtocolException expected) {
            return;
        }
        throw new AssertionError("a snapshot must not silently accept an invalid post ID");
    }

    private static int initialFlags(PlayPreChunkJoin.ActiveEffect effect) {
        return (effect.ambient() ? 1 : 0) | (effect.particles() ? 2 : 0) | (effect.icon() ? 4 : 0);
    }

    private static CompoundTag saved(CompoundTag... effects) {
        List<Tag> list = List.of(effects);
        return new CompoundTag(Map.of("active_effects", new ListTag(list.isEmpty() ? 0 : 10, list)));
    }

    private static CompoundTag simple(String id, int duration) {
        return new CompoundTag(Map.of("id", new StringTag("minecraft:" + id), "duration", new IntTag(duration)));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
