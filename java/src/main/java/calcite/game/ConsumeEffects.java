package calcite.game;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static calcite.game.MobEffects.number;

/** The consumable and death_protection effects read by world/consume_effects.calx. */
public final class ConsumeEffects {
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9/._-]*");
    private ConsumeEffects() {}

    public sealed interface Effect permits Apply, Remove, RemoveTag, ClearAll, Teleport, Sound {}
    public record Apply(List<MobEffects.Active> effects, float probability) implements Effect {
        public Apply { effects = List.copyOf(effects); }
    }
    public record Remove(List<MobEffects.Kind> kinds) implements Effect {
        public Remove { kinds = List.copyOf(kinds); }
    }
    public record RemoveTag(String name) implements Effect {}
    public enum ClearAll implements Effect { INSTANCE }
    public record Teleport(float diameter, boolean directionalParticles) implements Effect {}
    public record Sound(String name, Float range, boolean direct) implements Effect {}

    public static Optional<List<Effect>> read(Tag tag) {
        if (!(tag instanceof ListTag items)) return Optional.empty();
        var out = new ArrayList<Effect>();
        for (var item : items.elements()) {
            Effect e = readOne(item);
            if (e == null) return Optional.empty();
            out.add(e);
        }
        return Optional.of(List.copyOf(out));
    }

    public static List<Effect> deathEffects(Tag protection) {
        return protection instanceof CompoundTag c ? read(c.children().get("death_effects")).orElseGet(List::of) : List.of();
    }

    public static Optional<Sound> sound(Tag tag) {
        if (tag instanceof StringTag s) {
            return Optional.ofNullable(qualified(s.value())).map(name -> new Sound(name, null, false));
        }
        if (!(tag instanceof CompoundTag c) || !(c.children().get("sound_id") instanceof StringTag s))
            return Optional.empty();
        String name = qualified(s.value());
        Number range = number(c.children().get("range"));
        return name == null ? Optional.empty() : Optional.of(new Sound(name, range == null ? null : asFloat(range), true));
    }

    private static String qualified(String raw) {
        int split = raw.indexOf(':');
        String namespace = split <= 0 ? "minecraft" : raw.substring(0, split);
        String path = raw.substring(split + 1);
        return !namespace.equals("..") && NAMESPACE.matcher(namespace).matches() && PATH.matcher(path).matches()
                ? namespace + ":" + path : null;
    }

    private static Effect readOne(Tag tag) {
        if (!(tag instanceof CompoundTag c) || !(c.children().get("type") instanceof StringTag type)) return null;
        var m = c.children();
        return switch (MobEffects.path(type.value())) {
            case "apply_effects" -> apply(m);
            case "remove_effects" -> remove(m.get("effects"));
            case "clear_all_effects" -> ClearAll.INSTANCE;
            case "teleport_randomly" -> teleport(m);
            case "play_sound" -> sound(m.get("sound")).orElse(null);
            default -> null;
        };
    }

    private static Effect apply(Map<String,Tag> fields) {
        if (!(fields.get("effects") instanceof ListTag items)) return null;
        var effects = new ArrayList<MobEffects.Active>();
        for (var item : items.elements()) {
            var effect = MobEffects.read(item);
            if (effect.isEmpty()) return null;
            effects.add(effect.get());
        }
        var n = number(fields.getOrDefault("probability", new FloatTag(1F)));
        if (n == null) return null;
        float p = asFloat(n);
        return p >= 0 && p <= 1 ? new Apply(effects, p) : null;
    }

    private static Effect teleport(Map<String,Tag> fields) {
        var n = number(fields.getOrDefault("diameter", new FloatTag(16F)));
        var directional = number(fields.getOrDefault("directional_particles", new ByteTag((byte)1)));
        if (n == null || directional == null) return null;
        float d = asFloat(n);
        return d > 0 ? new Teleport(d, directional.doubleValue() != 0) : null;
    }

    private static Effect remove(Tag set) {
        if (set instanceof StringTag s) {
            if (s.value().startsWith("#")) return new RemoveTag(s.value().substring(1));
            return MobEffects.find(s.value()).map(k -> new Remove(List.of(k))).orElse(null);
        }
        if (!(set instanceof ListTag names)) return null;
        var kinds = new ArrayList<MobEffects.Kind>();
        for (var name : names.elements()) {
            if (!(name instanceof StringTag s)) return null;
            var kind = MobEffects.find(s.value());
            if (kind.isEmpty()) return null;
            kinds.add(kind.get());
        }
        return new Remove(kinds);
    }

    private static float asFloat(Number n) {
        float v = n.floatValue();
        return v == 0 ? 0F : v;
    }
}
