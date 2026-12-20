package calcite.wire;

import calcite.game.MobEffects;
import calcite.game.MobEffects.Details;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Passive stored item effect descriptors, with no path to apply effects. */
public final class StockItemEffectsData {
    public static final int LIMIT = 16;
    private static final int SOUND_ID_LIMIT = 256;
    private StockItemEffectsData() {}

    public enum Animation { NONE, EAT, DRINK, BLOCK, BOW, TRIDENT, CROSSBOW, SPYGLASS, TOOT_HORN, BRUSH, BUNDLE, SPEAR }
    public enum Type { APPLY_EFFECTS, REMOVE_EFFECTS, CLEAR_ALL_EFFECTS, TELEPORT_RANDOMLY, PLAY_SOUND }
    public static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    public static <E extends Enum<E>> E named(E[] values, String key) {
        for (E value : values) if (name(value).equals(key)) return value;
        return null;
    }

    public record Instance(Kind kind, List<Details> stages) {
        public Instance {
            Objects.requireNonNull(kind);
            stages = List.copyOf(stages);
            if (stages.isEmpty() || stages.size() > ScalarItemStacks.EFFECT_STAGES
                    || stages.stream().anyMatch(d -> d.amplifier() < 0 || d.amplifier() > 255))
                throw new IllegalArgumentException("stock effect stages outside bounds");
        }
        CompoundTag saved() { return new MobEffects.Active(kind, stages.getFirst(), stages.subList(1, stages.size())).saved(); }
        static Instance read(PacketReader r) throws ProtocolException {
            Kind kind = readKind(r);
            var stages = new ArrayList<Details>();
            do {
                if (stages.size() == ScalarItemStacks.EFFECT_STAGES) throw new ProtocolException("too many stock effect stages");
                int amp = Math.clamp(r.varInt(), 0, 255);
                stages.add(new Details(r.varInt(), amp, r.bool(), r.bool(), r.bool()));
            } while (r.bool());
            return new Instance(kind, stages);
        }
        void write(PacketWriter w) {
            w.varInt(kind.id());
            for (int i = 0; i < stages.size(); i++) {
                var d = stages.get(i);
                w.varInt(d.amplifier()).varInt(d.duration()).bool(d.ambient()).bool(d.visible())
                        .bool(d.showIcon()).bool(i + 1 < stages.size());
            }
        }
    }
    public sealed interface Effect permits Apply, Remove, Clear, Teleport, Sound {
        Type type();
        default CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("type", new StringTag("minecraft:" + name(type())));
            switch (this) {
                case Apply a -> {
                    fields.put("effects", new ListTag(a.effects().isEmpty() ? 0 : 10,
                            a.effects().stream().map(e -> (Tag)e.saved()).toList()));
                    if (a.probability() != 1F) fields.put("probability", new FloatTag(a.probability()));
                }
                case Remove r -> {
                    var ids = r.effects().stream().map(k -> (Tag)new StringTag("minecraft:" + k.path())).toList();
                    fields.put("effects", ids.size() == 1 ? ids.getFirst() : new ListTag(ids.isEmpty() ? 0 : 8, ids));
                }
                case Teleport t -> {
                    if (t.diameter() != 16F) fields.put("diameter", new FloatTag(t.diameter()));
                    if (!t.directionalParticles()) fields.put("directional_particles", flag(false));
                }
                case Sound s -> fields.put("sound", savedSound(s.id(), s.inlineSound(), s.fixedRange()));
                case Clear ignored -> { }
            }
            return new CompoundTag(fields);
        }
    }
    public record Apply(List<Instance> effects, float probability) implements Effect {
        public Apply {
            effects = List.copyOf(effects);
            if (effects.size() > LIMIT || !(probability >= 0 && probability <= 1))
                throw new IllegalArgumentException("stock applied-effect descriptor outside bounds");
        }
        public Type type() { return Type.APPLY_EFFECTS; }
    }
    public record Remove(List<Kind> effects) implements Effect {
        public Remove {
            effects = List.copyOf(effects);
            if (effects.size() > LIMIT) throw new IllegalArgumentException("too many stock effect names");
        }
        public Type type() { return Type.REMOVE_EFFECTS; }
    }
    public enum Clear implements Effect {
        INSTANCE;
        public Type type() { return Type.CLEAR_ALL_EFFECTS; }
    }
    public record Teleport(float diameter, boolean directionalParticles) implements Effect {
        public Teleport {
            if (!(diameter > 0 && Float.isFinite(diameter))) throw new IllegalArgumentException("invalid stock diameter");
        }
        public Type type() { return Type.TELEPORT_RANDOMLY; }
    }
    public record Sound(String id, boolean inlineSound, Float fixedRange) implements Effect {
        public Sound(String id) { this(id, false, null); }
        public Sound {
            if (!ScalarItemStacks.stockModelId(id) || !inlineSound && fixedRange != null)
                throw new IllegalArgumentException("invalid stock sound ID");
        }
        public Type type() { return Type.PLAY_SOUND; }
    }

    public record Consumable(float seconds, Animation animation, String sound, boolean particles, List<Effect> effects,
                             boolean inlineSound, Float fixedRange) implements ScalarItemStacks.Value {
        public Consumable(float seconds, Animation animation, String sound, boolean particles, List<Effect> effects) {
            this(seconds, animation, sound, particles, effects, false, null);
        }
        public Consumable {
            if (!(seconds >= 0 && Float.isFinite(seconds)) || sound != null && !ScalarItemStacks.stockModelId(sound)
                    || sound == null && inlineSound || !inlineSound && fixedRange != null)
                throw new IllegalArgumentException("invalid stock consumable metadata");
            Objects.requireNonNull(animation);
            effects = bounded(effects);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (seconds != 1.6F) fields.put("consume_seconds", new FloatTag(seconds));
            if (animation != Animation.EAT) fields.put("animation", new StringTag(name(animation)));
            if (sound != null) fields.put("sound", savedSound(sound, inlineSound, fixedRange));
            if (!particles) fields.put("has_consume_particles", flag(false));
            if (!effects.isEmpty()) fields.put("on_consume_effects", savedEffects(effects));
            return new CompoundTag(fields);
        }
        static Consumable read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            float seconds = r.f32();
            int id = r.varInt();
            var animation = id < 0 || id >= Animation.values().length ? Animation.NONE : Animation.values()[id];
            SoundHolder sound = r.bool() ? readSound(items, r) : null;
            boolean particles = r.bool();
            var effects = readEffects(items, r);
            if (!(seconds >= 0 && Float.isFinite(seconds))) throw new ProtocolException("invalid stock consume time");
            return sound == null ? new Consumable(seconds, animation, null, particles, effects)
                    : new Consumable(seconds, animation, sound.id(), particles, effects, sound.inline(), sound.range());
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            w.f32(seconds).varInt(animation.ordinal()).bool(sound != null);
            if (sound != null) writeSound(items, w, sound, inlineSound, fixedRange);
            w.bool(particles);
            writeEffects(items, w, effects);
        }
    }
    public record Protection(List<Effect> effects) implements ScalarItemStacks.Value {
        public Protection { effects = bounded(effects); }
        public CompoundTag saved() {
            return effects.isEmpty() ? new CompoundTag(java.util.Map.of())
                    : new CompoundTag(java.util.Map.of("death_effects", savedEffects(effects)));
        }
        static Protection read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            return new Protection(readEffects(items, r));
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException { writeEffects(items, w, effects); }
    }

    private static Kind readKind(PacketReader r) throws ProtocolException {
        return MobEffects.REGISTRY.get(r.count(MobEffects.REGISTRY.size() - 1));
    }
    private static ListTag savedEffects(List<Effect> effects) {
        return new ListTag(10, effects.stream().map(e -> (Tag)e.saved()).toList());
    }
    private static List<Effect> bounded(List<Effect> effects) {
        effects = List.copyOf(effects);
        if (effects.size() > LIMIT) throw new IllegalArgumentException("too many stock effect descriptors");
        return effects;
    }
    private static ByteTag flag(boolean value) { return new ByteTag((byte)(value ? 1 : 0)); }

    private record SoundHolder(String id, boolean inline, Float range) {}
    private static Tag savedSound(String id, boolean inline, Float range) {
        var name = new StringTag(id);
        if (!inline) return name;
        if (range == null) return new CompoundTag(Map.of("sound_id", name));
        return new CompoundTag(Map.of("sound_id", name, "range", new FloatTag(range == 0f ? 0f : range)));
    }
    private static SoundHolder readSound(ScalarItemStacks items, PacketReader r) throws ProtocolException {
        int id = r.varInt();
        if (id < 0) throw new ProtocolException("negative stock effects sound holder");
        if (id == 0) {
            String name = ConfigurationPackets.id(r.string(SOUND_ID_LIMIT));
            if (!ScalarItemStacks.stockModelId(name)) throw new ProtocolException("invalid stock effects sound identifier");
            return new SoundHolder(name, true, r.bool() ? r.f32() : null);
        }
        try { return new SoundHolder(items.stockBreakSoundName(id - 1), false, null); }
        catch (IndexOutOfBoundsException invalid) { throw new ProtocolException("unknown stock effects sound"); }
    }
    private static void writeSound(ScalarItemStacks items, PacketWriter w, String name, boolean inline, Float range)
            throws ProtocolException {
        if (inline) {
            w.varInt(0).string(name, SOUND_ID_LIMIT).bool(range != null);
            if (range != null) w.f32(range);
        } else {
            int id = items.stockSoundId(name);
            if (id < 0) throw new ProtocolException("unknown stock effects sound");
            w.varInt(id + 1);
        }
    }
    private static List<Effect> readEffects(ScalarItemStacks items, PacketReader r) throws ProtocolException {
        int count = r.varInt();
        if(count<0)throw StockItemWireDiagnostic.failure("java.lang.IllegalArgumentException: Illegal Capacity: "+count);
        var result = new ArrayList<Effect>(Math.min(count,LIMIT));
        try {
            for (int i = 0; i < count; i++) {
                int type=r.varInt();
                if(type<0||type>=Type.values().length)throw StockItemWireDiagnostic.unknownId(type);
                if(i>=LIMIT)throw new ProtocolException("too many stock effect descriptors");
                result.add(switch (Type.values()[type]) {
                case APPLY_EFFECTS -> {
                    int n = r.count(LIMIT);
                    var effects = new ArrayList<Instance>(n);
                    for (int j = 0; j < n; j++) effects.add(Instance.read(r));
                    yield new Apply(effects,r.f32());
                }
                case REMOVE_EFFECTS -> {
                    int size = r.count(LIMIT + 1);
                    if (size == 0) throw new ProtocolException("stock mob effect tags are outside the detached subset");
                    var names = new ArrayList<Kind>(size - 1);
                    for (int j = 1; j < size; j++) names.add(readKind(r));
                    yield new Remove(names);
                }
                case CLEAR_ALL_EFFECTS -> Clear.INSTANCE;
                case TELEPORT_RANDOMLY -> new Teleport(r.f32(), r.bool());
                case PLAY_SOUND -> {
                    var sound = readSound(items, r);
                    yield new Sound(sound.id(), sound.inline(), sound.range());
                }
                });
            }
        } catch (IllegalArgumentException invalid) {
            throw new ProtocolException("invalid stock effect descriptor");
        }
        return result;
    }
    private static void writeEffects(ScalarItemStacks items, PacketWriter w, List<Effect> list) throws ProtocolException {
        w.varInt(list.size());
        for (var effect : list) {
            w.varInt(effect.type().ordinal());
            switch (effect) {
                case Apply a -> {
                    w.varInt(a.effects().size());
                    for (var d : a.effects()) d.write(w);
                    w.f32(a.probability());
                }
                case Remove r -> {
                    w.varInt(1 + r.effects().size());
                    for (var kind : r.effects()) w.varInt(kind.id());
                }
                case Clear ignored -> { }
                case Teleport t -> w.f32(t.diameter()).bool(t.directionalParticles());
                case Sound sound -> writeSound(items, w, sound.id(), sound.inlineSound(), sound.fixedRange());
            }
        }
    }

    private static Kind kind(String id) { return MobEffects.find(id).orElseThrow(); }
    private static Instance stockEffect(String kind, int duration, int amp) {
        return new Instance(kind(kind), List.of(new Details(duration, amp, false, true, true)));
    }
    private static Consumable stockFood(float seconds, Animation animation, String sound, boolean particles, Effect... effects) {
        return new Consumable(seconds, animation, sound, particles, List.of(effects));
    }

    static Consumable defaultConsumable(int item) {
        return switch (item) {
            case 1030, 1084, 1090, 1120, 1121, 1214, 1215, 1216, 1218, 1219, 1260, 1280, 1284, 1285, 1287,
                    1403, 1404, 1405, 1408, 1417, 1425, 1426, 1427, 1440, 1441, 1463, 1465, 1518, 1551, 1552 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true);
            case 1123 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("regeneration", 100, 1), stockEffect("absorption", 2400, 0)), 1.0F));
            case 1124 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("regeneration", 400, 1), stockEffect("resistance", 6000, 0), stockEffect("fire_resistance", 6000, 0), stockEffect("absorption", 2400, 3)), 1.0F));
            case 1158 -> stockFood(1.6F, Animation.DRINK, "minecraft:entity.generic.drink", false, Clear.INSTANCE);
            case 1217 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("poison", 1200, 1), stockEffect("hunger", 300, 2), stockEffect("nausea", 300, 0)), 1.0F));
            case 1281 -> stockFood(0.8F, Animation.EAT, "minecraft:entity.generic.eat", true);
            case 1286 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("hunger", 600, 0)), 0.3F));
            case 1288 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("hunger", 600, 0)), 0.8F));
            case 1295 -> stockFood(1.6F, Animation.DRINK, "minecraft:entity.generic.drink", false);
            case 1296 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("poison", 100, 0)), 1.0F));
            case 1406 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Apply(List.of(stockEffect("poison", 100, 0)), 0.6F));
            case 1459 -> stockFood(1.6F, Animation.EAT, "minecraft:entity.generic.eat", true, new Teleport(16.0F, true));
            case 1559 -> stockFood(2.0F, Animation.DRINK, "minecraft:item.honey_bottle.drink", false, new Remove(List.of(kind("minecraft:poison"))));
            case 1685 -> stockFood(1.6F, Animation.DRINK, "minecraft:entity.generic.drink", false, new Sound("minecraft:item.ominous_bottle.dispose"));
            default -> null;
        };
    }

    static Protection defaultProtection(int item) {
        return item == 1479 ? new Protection(List.of(Clear.INSTANCE, new Apply(List.of(stockEffect("regeneration", 900, 1), stockEffect("absorption", 100, 1), stockEffect("fire_resistance", 800, 0)), 1.0F))) : null;
    }
}
