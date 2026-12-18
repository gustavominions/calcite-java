package calcite.game;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static calcite.game.MobEffects.Category.*;
import static calcite.game.MobEffects.Tick.*;

/** Stock effect definitions and MobEffectInstance state from world/effects.calx. */
public final class MobEffects {
    private MobEffects() {}

    public enum Category { BENEFICIAL, HARMFUL, NEUTRAL }

    public enum Tick {
        NEVER, HEALS, POISONS, WITHERS, HEALS_NOW, HARMS_NOW, ABSORBS,
        PLAYERS, PLAYERS_NOW, PLAYERS_AT_END, FREEZES
    }

    public record Modifier(int attribute, String path, double amount, int operation) {}
    public record Particle(int id, Integer argb) {}

    public enum Kind {
        SPEED(BENEFICIAL, 3402751, new Modifier(26, "effect.speed", .2F, 2)),
        SLOWNESS(HARMFUL, 9154528, new Modifier(26, "effect.slowness", -.15F, 2)),
        HASTE(BENEFICIAL, 14270531, new Modifier(5, "effect.haste", .1F, 2)),
        MINING_FATIGUE(HARMFUL, 4866583, new Modifier(5, "effect.mining_fatigue", -.1F, 2)),
        STRENGTH(BENEFICIAL, 16762624, new Modifier(3, "effect.strength", 3, 0)),
        INSTANT_HEALTH(BENEFICIAL, 16262179, HEALS_NOW),
        INSTANT_DAMAGE(HARMFUL, 11101546, HARMS_NOW),
        JUMP_BOOST(BENEFICIAL, 16646020, new Modifier(29, "effect.jump_boost", 1, 0)),
        NAUSEA(HARMFUL, 5578058),
        REGENERATION(BENEFICIAL, 13458603, HEALS),
        RESISTANCE(BENEFICIAL, 9520880),
        FIRE_RESISTANCE(BENEFICIAL, 16750848),
        WATER_BREATHING(BENEFICIAL, 10017472),
        INVISIBILITY(BENEFICIAL, 16185078, new Modifier(38, "effect.waypoint_transmit_range_hide", -1, 2)),
        BLINDNESS(HARMFUL, 2039587),
        NIGHT_VISION(BENEFICIAL, 12779366),
        HUNGER(HARMFUL, 5797459, PLAYERS),
        WEAKNESS(HARMFUL, 4738376, new Modifier(3, "effect.weakness", -4, 0)),
        POISON(HARMFUL, 8889187, POISONS),
        WITHER(HARMFUL, 7561558, WITHERS),
        HEALTH_BOOST(BENEFICIAL, 16284963, new Modifier(23, "effect.health_boost", 4, 0)),
        ABSORPTION(BENEFICIAL, 2445989, Type.ENTITY_EFFECT,
                new Modifier(22, "effect.absorption", 4, 0), null, ABSORBS),
        SATURATION(BENEFICIAL, 16262179, PLAYERS_NOW),
        GLOWING(NEUTRAL, 9740385),
        LEVITATION(HARMFUL, 13565951),
        LUCK(BENEFICIAL, 5882118, new Modifier(21, "effect.luck", 1, 0)),
        UNLUCK(HARMFUL, 12624973, new Modifier(21, "effect.unluck", -1, 0)),
        SLOW_FALLING(BENEFICIAL, 15978425),
        CONDUIT_POWER(BENEFICIAL, 1950417),
        DOLPHINS_GRACE(BENEFICIAL, 8954814),
        BAD_OMEN(NEUTRAL, 745784, Type.ENTITY_EFFECT, null, "event.mob_effect.bad_omen", PLAYERS),
        HERO_OF_THE_VILLAGE(BENEFICIAL, 4521796),
        DARKNESS(HARMFUL, 2696993),
        TRIAL_OMEN(NEUTRAL, 1484454, Type.TRIAL_OMEN, null, "event.mob_effect.trial_omen", NEVER),
        RAID_OMEN(NEUTRAL, 14565464, Type.RAID_OMEN, null, "event.mob_effect.raid_omen", PLAYERS_AT_END),
        WIND_CHARGED(HARMFUL, 12438015, Type.SMALL_GUST),
        WEAVING(HARMFUL, 7891290, Type.ITEM_COBWEB),
        OOZING(HARMFUL, 10092451, Type.ITEM_SLIME),
        INFESTED(HARMFUL, 9214860, Type.INFESTED),
        BREATH_OF_THE_NAUTILUS(BENEFICIAL, 65518),
        FREEZING(HARMFUL, 10415854, Type.FREEZING, null, "event.mob_effect.freezing", FREEZES);

        private final Category category;
        private final int color;
        private final Type particle;
        private final Modifier modifier;
        private final String sound;
        private final Tick tick;
        private final String path;

        Kind(Category category, int color) {
            this(category, color, Type.ENTITY_EFFECT, null, null, NEVER);
        }

        Kind(Category category, int color, Modifier modifier) {
            this(category, color, Type.ENTITY_EFFECT, modifier, null, NEVER);
        }

        Kind(Category category, int color, Tick tick) {
            this(category, color, Type.ENTITY_EFFECT, null, null, tick);
        }

        Kind(Category category, int color, Type particle) {
            this(category, color, particle, null, null, NEVER);
        }

        Kind(Category category, int color, Type particle, Modifier modifier, String sound, Tick tick) {
            this.category = category;
            this.color = color;
            this.particle = particle;
            this.modifier = modifier;
            this.sound = sound;
            this.tick = tick;
            this.path = name().toLowerCase(Locale.ROOT);
        }

        public int id() { return ordinal(); }
        public String path() { return path; }
        public Category category() { return category; }
        public int color() { return color; }
        public Optional<Modifier> modifier() { return Optional.ofNullable(modifier); }
        public Optional<String> sound() { return Optional.ofNullable(sound); }
        public Tick tick() { return tick; }

        public Particle particle(boolean ambient) {
            Integer argb = particle == Type.ENTITY_EFFECT ? ((ambient ? 38 : 255) << 24) | (color & 0xffffff) : null;
            return new Particle(particle.ordinal(), argb);
        }

        public boolean shouldTick(int count, int amplifier) {
            return switch (tick) {
                case HEALS -> every(count, 50, amplifier);
                case POISONS -> every(count, 25, amplifier);
                case WITHERS -> every(count, 40, amplifier);
                case HEALS_NOW, HARMS_NOW, PLAYERS_NOW -> count >= 1;
                case ABSORBS, PLAYERS, FREEZES -> true;
                case PLAYERS_AT_END -> count == 1;
                case NEVER -> false;
            };
        }

        public boolean instantaneous() {
            return tick == HEALS_NOW || tick == HARMS_NOW || tick == PLAYERS_NOW;
        }
    }

    private static final Kind[] KINDS = Kind.values();
    public static final List<Kind> REGISTRY = List.of(KINDS);

    static String path(String name) {
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    public static Optional<Kind> find(String name) {
        String path = path(name);
        for (var kind : KINDS) {
            if (kind.path().equals(path)) return Optional.of(kind);
        }
        return Optional.empty();
    }

    private static boolean every(int count, int base, int amplifier) {
        int interval = base >> amplifier;
        return interval <= 0 || count % interval == 0;
    }

    public static float jumpBoostPower(int amplifier) {
        return amplifier < 0 ? 0F : .1F * (amplifier + 1F);
    }

    public record Details(int duration, int amplifier, boolean ambient, boolean visible, boolean showIcon) {
        public Details(int duration, int amplifier) { this(duration, amplifier, false, true, true); }

        public boolean infinite() { return duration == -1; }
        public boolean remaining() { return infinite() || duration > 0; }

        private boolean shorterThan(Details other) {
            return !infinite() && (duration < other.duration || other.infinite());
        }

        private Details withDuration(int value) {
            return new Details(value, amplifier, ambient, visible, showIcon);
        }

        private Details tickDown() {
            return infinite() || duration == 0 ? this : withDuration(duration - 1);
        }
    }

    public static final class Active {
        private final Kind kind;
        private final List<Details> chain;

        public Active(Kind kind, int duration, int amplifier) {
            this(kind, new Details(duration, Math.clamp(amplifier, 0, 255)), List.of());
        }

        public Active(Kind kind, Details now, List<Details> hidden) {
            this.kind = Objects.requireNonNull(kind);
            chain = new ArrayList<>(1 + hidden.size());
            chain.add(Objects.requireNonNull(now));
            chain.addAll(List.copyOf(hidden));
        }

        public Kind kind() { return kind; }
        public Details now() { return chain.getFirst(); }
        public int duration() { return now().duration(); }
        public int amplifier() { return now().amplifier(); }
        public List<Details> hidden() { return List.copyOf(chain.subList(1, chain.size())); }
        public boolean remaining() { return now().remaining(); }

        public Active copy() { return new Active(kind, now(), hidden()); }

        public boolean update(Details take) { return updateAt(0, take); }

        private boolean updateAt(int at, Details take) {
            var old = chain.get(at);
            int amp = old.amplifier(), duration = old.duration();
            boolean changed = false;
            if (take.amplifier() > amp) {
                if (take.shorterThan(old)) chain.add(at + 1, old);
                amp = take.amplifier();
                duration = take.duration();
                changed = true;
            } else if (old.shorterThan(take)) {
                if (take.amplifier() == amp) {
                    duration = take.duration();
                    changed = true;
                } else if (at + 1 == chain.size()) {
                    chain.add(take);
                } else {
                    updateAt(at + 1, take);
                }
            }
            boolean ambient = old.ambient();
            if ((!take.ambient() && ambient) || changed) {
                ambient = take.ambient();
                changed = true;
            }
            if (take.visible() != old.visible() || take.showIcon() != old.showIcon()) changed = true;
            chain.set(at, new Details(duration, amp, ambient, take.visible(), take.showIcon()));
            return changed;
        }

        public boolean tickDown() {
            chain.replaceAll(Details::tickDown);
            if (duration() != 0 || chain.size() == 1) return false;
            chain.removeFirst();
            return true;
        }

        public Active scaled(float scale) {
            var d = now();
            if (!d.infinite() && d.duration() != 0)
                d = d.withDuration(Math.max(1, (int) Math.floor(d.duration() * scale)));
            return new Active(kind, d, List.of());
        }

        public CompoundTag saved() {
            CompoundTag next = null;
            for (int i = chain.size() - 1; i >= 0; i--) {
                var d = chain.get(i);
                var t = new LinkedHashMap<String, Tag>();
                // the original writes java hash buckets, then insertion order inside a bucket
                if (d.duration() != 0) t.put("duration", new IntTag(d.duration()));
                t.put("show_icon", flag(d.showIcon()));
                if (next != null) t.put("hidden_effect", next);
                if (d.amplifier() != 0) t.put("amplifier", new ByteTag((byte) d.amplifier()));
                if (d.ambient()) t.put("ambient", flag(true));
                if (i == 0) t.put("id", new StringTag("minecraft:" + kind.path()));
                if (!d.visible()) t.put("show_particles", flag(false));
                next = new CompoundTag(t);
            }
            return next;
        }
    }

    public static Optional<Active> read(Tag tag) {
        if (!(tag instanceof CompoundTag c) || !(c.children().get("id") instanceof StringTag id))
            return Optional.empty();
        var kind = find(id.value());
        if (kind.isEmpty()) return Optional.empty();
        var chain = new ArrayList<Details>();
        for (Tag next = tag; next != null;) {
            if (!(next instanceof CompoundTag fields)) return Optional.empty();
            Map<String, Tag> m = fields.children();
            var d = details(m);
            if (d == null) return Optional.empty();
            chain.add(d);
            next = m.get("hidden_effect");
        }
        return Optional.of(new Active(kind.get(), chain.getFirst(), chain.subList(1, chain.size())));
    }

    /** A malformed member invalidates the list; duplicate effects replace their first occurrence. */
    public static List<Active> readAll(Tag tag) {
        if (!(tag instanceof ListTag items)) return List.of();
        var out = new LinkedHashMap<Kind, Active>();
        for (Tag item : items.elements()) {
            var e = read(item);
            if (e.isEmpty()) return List.of();
            out.put(e.get().kind(), e.get());
        }
        return List.copyOf(out.values());
    }

    private static Details details(Map<String, Tag> m) {
        Number amp = number(m.getOrDefault("amplifier", new IntTag(0)));
        Number duration = number(m.getOrDefault("duration", new IntTag(0)));
        Number ambient = number(m.getOrDefault("ambient", flag(false)));
        Number visible = number(m.getOrDefault("show_particles", flag(true)));
        Number icon = number(m.getOrDefault("show_icon", m.getOrDefault("show_particles", flag(true))));
        if (amp == null || duration == null || ambient == null || visible == null || icon == null) return null;
        return new Details(duration.intValue(), amp.intValue() & 255, ambient.doubleValue() != 0,
                visible.doubleValue() != 0, icon.doubleValue() != 0);
    }

    static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag b -> b.value();
            case ShortTag s -> s.value();
            case IntTag i -> i.value();
            case LongTag l -> l.value();
            case FloatTag f -> f.value();
            case DoubleTag d -> d.value();
            case null, default -> null;
        };
    }

    private static ByteTag flag(boolean value) { return new ByteTag((byte) (value ? 1 : 0)); }
}
