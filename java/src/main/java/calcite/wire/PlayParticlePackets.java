package calcite.wire;

import calcite.world.BlockPos;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Stock protocol 779 level particles. The option shape is selected by the registry ID, never guessed. */
public final class PlayParticlePackets {
    private static final int ID = id(CLIENTBOUND, "level_particles");
    private PlayParticlePackets() {}

    public enum Layout {
        SIMPLE, BLOCK, INTEGER, DECIMAL, COLOR, GEYSER_IMPULSE, SPELL, DUST, DUST_TRANSITION,
        VIBRATION, TRAIL, SHRIEK, ITEM_TEMPLATE
    }

    /** Ordinals match the pinned original's stock particle_type registry. */
    public enum Type {
        ANGRY_VILLAGER, BLOCK, BLOCK_MARKER, BUBBLE, SULFUR_BUBBLES,
        NOXIOUS_GAS, NOXIOUS_GAS_CLOUD, GEYSER, GEYSER_BASE, GEYSER_POOF,
        GEYSER_PLUME, CLOUD, COPPER_FIRE_FLAME, CRIT, DAMAGE_INDICATOR,
        DRAGON_BREATH, DRIPPING_LAVA, FALLING_LAVA, LANDING_LAVA, DRIPPING_WATER,
        FALLING_WATER, DUST, DUST_COLOR_TRANSITION, EFFECT, ELDER_GUARDIAN,
        ENCHANTED_HIT, ENCHANT, END_ROD, ENTITY_EFFECT, EXPLOSION_EMITTER,
        EXPLOSION, FREEZING, GUST, SMALL_GUST, GUST_EMITTER_LARGE,
        GUST_EMITTER_SMALL, SONIC_BOOM, FALLING_DUST, FIREWORK, FISHING,
        FLAME, INFESTED, CHERRY_LEAVES, PALE_OAK_LEAVES, RED_POPLAR_LEAVES,
        ORANGE_POPLAR_LEAVES, YELLOW_POPLAR_LEAVES, TINTED_LEAVES, SCULK_SOUL, SCULK_CHARGE,
        SCULK_CHARGE_POP, SOUL_FIRE_FLAME, SOUL, FLASH, HAPPY_VILLAGER,
        COMPOSTER, HEART, INSTANT_EFFECT, ITEM, VIBRATION,
        TRAIL, PAUSE_MOB_GROWTH, RESET_MOB_GROWTH, ITEM_SLIME, ITEM_COBWEB,
        LARGE_SMOKE, LAVA, MYCELIUM, NOTE, POOF,
        PORTAL, RAIN, SMOKE, WHITE_SMOKE, SNEEZE,
        SPIT, SQUID_INK, SWEEP_ATTACK, TOTEM_OF_UNDYING, UNDERWATER,
        SPLASH, WITCH, BUBBLE_POP, CURRENT_DOWN, BUBBLE_COLUMN_UP,
        NAUTILUS, DOLPHIN, CAMPFIRE_COSY_SMOKE, CAMPFIRE_SIGNAL_SMOKE, DRIPPING_HONEY,
        FALLING_HONEY, LANDING_HONEY, FALLING_NECTAR, FALLING_SPORE_BLOSSOM, ASH,
        CRIMSON_SPORE, WARPED_SPORE, SPORE_BLOSSOM_AIR, DRIPPING_OBSIDIAN_TEAR, FALLING_OBSIDIAN_TEAR,
        LANDING_OBSIDIAN_TEAR, REVERSE_PORTAL, WHITE_ASH, SMALL_FLAME, SNOWFLAKE,
        DRIPPING_DRIPSTONE_LAVA, FALLING_DRIPSTONE_LAVA, DRIPPING_DRIPSTONE_WATER, FALLING_DRIPSTONE_WATER, GLOW_SQUID_INK,
        GLOW, WAX_ON, WAX_OFF, ELECTRIC_SPARK, SCRAPE,
        SHRIEK, EGG_CRACK, DUST_PLUME, TRIAL_SPAWNER_DETECTION, TRIAL_SPAWNER_DETECTION_OMINOUS,
        VAULT_CONNECTION, DUST_PILLAR, OMINOUS_SPAWNING, RAID_OMEN, TRIAL_OMEN,
        BLOCK_CRUMBLE, FIREFLY, SULFUR_CUBE_GOO;

        public String key() { return "minecraft:" + name().toLowerCase(java.util.Locale.ROOT); }

        public Layout layout() {
            return switch (this) {
                case BLOCK, BLOCK_MARKER, FALLING_DUST, DUST_PILLAR, BLOCK_CRUMBLE -> Layout.BLOCK;
                case GEYSER, GEYSER_PLUME -> Layout.INTEGER;
                case GEYSER_BASE, GEYSER_POOF -> Layout.GEYSER_IMPULSE;
                case DRAGON_BREATH, SCULK_CHARGE, CURRENT_DOWN, BUBBLE_COLUMN_UP -> Layout.DECIMAL;
                case ENTITY_EFFECT, TINTED_LEAVES, FLASH -> Layout.COLOR;
                case EFFECT, INSTANT_EFFECT -> Layout.SPELL;
                case DUST -> Layout.DUST;
                case DUST_COLOR_TRANSITION -> Layout.DUST_TRANSITION;
                case VIBRATION -> Layout.VIBRATION;
                case TRAIL -> Layout.TRAIL;
                case SHRIEK -> Layout.SHRIEK;
                case ITEM -> Layout.ITEM_TEMPLATE;
                default -> Layout.SIMPLE;
            };
        }
        public static Optional<Type> byKey(String key) {
            return Optional.ofNullable(TYPES_BY_KEY.get(key));
        }
        public static Optional<Type> byId(int id) {
            return id < 0 || id >= TYPES.length ? Optional.empty() : Optional.of(TYPES[id]);
        }
    }
    private static final Type[] TYPES = Type.values();
    private static final java.util.Map<String, Type> TYPES_BY_KEY = java.util.Arrays.stream(TYPES)
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Type::key, t -> t));

    public enum Randomization { DEFAULT, ALTERNATIVE, ALTERNATIVE_WITH_SPEED }
    private static final Randomization[] RANDOMIZATION = Randomization.values();
    public sealed interface Options permits Simple, Block, IntegerOption, Decimal, Color, GeyserImpulse,
            Spell, Dust, DustTransition, BlockVibration, EntityVibration, Trail, Shriek, ItemTemplate {}
    public enum Simple implements Options { INSTANCE }
    /** A global block state ID, not a block type ID. */
    public record Block(int state) implements Options {
        public Block { if (state < 0) throw new IllegalArgumentException("negative particle block state ID"); }
    }
    public record IntegerOption(int value) implements Options {}
    /** The meaning depends on Type: power, roll, radius, or bubble-pop chance. */
    public record Decimal(float value) implements Options {}
    public record Color(int packed) implements Options {}
    public record GeyserImpulse(int waterBlocks, float impulse) implements Options {}
    public record Spell(int color, float power) implements Options {}
    public record Dust(int color, float scale) implements Options {}
    public record DustTransition(int from, int to, float scale) implements Options {}
    public record BlockVibration(BlockPos target, int arrivalTicks) implements Options {
        public BlockVibration { Objects.requireNonNull(target); }
    }
    public record EntityVibration(int entityId, float yOffset, int arrivalTicks) implements Options {}
    public record Trail(double targetX, double targetY, double targetZ, int color, int duration) implements Options {}
    public record Shriek(int delay) implements Options {}
    public record ItemTemplate(ScalarItemStacks.Stack stack) implements Options {
        public ItemTemplate { Objects.requireNonNull(stack); }
    }

    public record Particle(Type type, Options options) {
        public Particle {
            Objects.requireNonNull(type);
            if (type.layout() != shape(Objects.requireNonNull(options)))
                throw new IllegalArgumentException("particle options do not match " + type.key());
        }
    }

    public record Update(Particle particle, boolean overrideLimiter, boolean alwaysShow,
                         double x, double y, double z, float xDist, float yDist, float zDist,
                         float xMaxSpeed, float yMaxSpeed, float zMaxSpeed, int count, Randomization randomization) {
        public Update { Objects.requireNonNull(particle); Objects.requireNonNull(randomization); }
        public byte[] encode() throws ProtocolException {
            var w = new PacketWriter(96).varInt(ID).varInt(particle.type().ordinal());
            writeOptions(w, particle.options());
            return finish(w.bool(overrideLimiter).bool(alwaysShow).f64(x).f64(y).f64(z)
                    .f32(xDist).f32(yDist).f32(zDist).f32(xMaxSpeed).f32(yMaxSpeed).f32(zMaxSpeed)
                    .varInt(count).varInt(randomization.ordinal()));
        }
    }

    public static Update decode(byte[] body) throws ProtocolException {
        var r = expect(body, ID);
        int n = r.varInt();
        if (n < 0 || n >= TYPES.length) throw new ProtocolException("unknown stock particle type " + n);
        Type type = TYPES[n];
        var particle = new Particle(type, readOptions(r, type.layout()));
        boolean override = r.bool(), always = r.bool();
        double x = r.f64(), y = r.f64(), z = r.f64();
        float dx = r.f32(), dy = r.f32(), dz = r.f32();
        float sx = r.f32(), sy = r.f32(), sz = r.f32();
        int count = r.varInt(), mode = r.varInt();
        if (mode < 0 || mode >= RANDOMIZATION.length) throw new ProtocolException("unknown particle randomization " + mode);
        r.finish();
        return new Update(particle, override, always, x, y, z, dx, dy, dz, sx, sy, sz, count, RANDOMIZATION[mode]);
    }

    public interface OptionReader {
        void particleTemplate(PacketReader r)throws ProtocolException;
        void block(PacketReader r)throws ProtocolException;
    }

    /** The damage/layout owner reads item options; the pinned particle registry determines all other boundaries. */
    public static void visitOption(PacketReader r,OptionReader fields)throws ProtocolException {
        int id=r.varInt();var type=Type.byId(id).orElseThrow(()->new ProtocolException("unknown particle layout "+id));
        if(type.layout()==Layout.ITEM_TEMPLATE)fields.particleTemplate(r);
        else if(type.layout()==Layout.BLOCK)fields.block(r);
        else readOptions(r,type.layout());
    }
    public static void visitLevelItem(byte[] bytes,OptionReader fields)throws ProtocolException {
        var r=expect(bytes,ID);
        visitOption(r,fields);
        r.bytes(50); // two flags, three doubles and six floats
        r.varInt();r.ordinal(RANDOMIZATION.length);r.finish();
    }
    static Options readOptions(PacketReader r, Layout shape) throws ProtocolException {
        return switch (shape) {
            case SIMPLE -> Simple.INSTANCE;
            case BLOCK -> {
                int state = r.varInt();
                if (state < 0) throw new ProtocolException("negative particle block state ID");
                yield new Block(state);
            }
            case INTEGER -> new IntegerOption(r.i32());
            case DECIMAL -> new Decimal(r.f32());
            case COLOR -> new Color(r.i32());
            case GEYSER_IMPULSE -> new GeyserImpulse(r.i32(), r.f32());
            case SPELL -> new Spell(r.i32(), r.f32());
            case DUST -> new Dust(r.i32(), r.f32());
            case DUST_TRANSITION -> new DustTransition(r.i32(), r.i32(), r.f32());
            case VIBRATION -> switch(r.varInt()) {
                case 0 -> new BlockVibration(BlockPos.unpack(r.i64()),r.varInt());
                case 1 -> new EntityVibration(r.varInt(),r.f32(),r.varInt());
                default -> throw new ProtocolException("unknown vibration position source");
            };
            case TRAIL -> new Trail(r.f64(), r.f64(), r.f64(), r.i32(), r.varInt());
            case SHRIEK -> new Shriek(r.varInt());
            case ITEM_TEMPLATE -> new ItemTemplate(ScalarItemStacks.builtin().stockTemplateCodec().read(r));
        };
    }
    private static Layout shape(Options value) {
        return switch (value) {
            case Simple ignored -> Layout.SIMPLE;
            case Block ignored -> Layout.BLOCK;
            case IntegerOption ignored -> Layout.INTEGER;
            case Decimal ignored -> Layout.DECIMAL;
            case Color ignored -> Layout.COLOR;
            case GeyserImpulse ignored -> Layout.GEYSER_IMPULSE;
            case Spell ignored -> Layout.SPELL;
            case Dust ignored -> Layout.DUST;
            case DustTransition ignored -> Layout.DUST_TRANSITION;
            case BlockVibration ignored -> Layout.VIBRATION;
            case EntityVibration ignored -> Layout.VIBRATION;
            case Trail ignored -> Layout.TRAIL;
            case Shriek ignored -> Layout.SHRIEK;
            case ItemTemplate ignored -> Layout.ITEM_TEMPLATE;
        };
    }
    static void writeOptions(PacketWriter w, Options value) throws ProtocolException {
        switch (value) {
            case Simple ignored -> { }
            case Block block -> w.varInt(block.state());
            case IntegerOption n -> w.i32(n.value());
            case Decimal f -> w.f32(f.value());
            case Color c -> w.i32(c.packed());
            case GeyserImpulse g -> w.i32(g.waterBlocks()).f32(g.impulse());
            case Spell s -> w.i32(s.color()).f32(s.power());
            case Dust d -> w.i32(d.color()).f32(d.scale());
            case DustTransition d -> w.i32(d.from()).i32(d.to()).f32(d.scale());
            case BlockVibration v -> w.varInt(0).i64(v.target().pack()).varInt(v.arrivalTicks());
            case EntityVibration v -> w.varInt(1).varInt(v.entityId()).f32(v.yOffset()).varInt(v.arrivalTicks());
            case Trail t -> w.f64(t.targetX()).f64(t.targetY()).f64(t.targetZ()).i32(t.color()).varInt(t.duration());
            case Shriek s -> w.varInt(s.delay());
            case ItemTemplate t -> ScalarItemStacks.builtin().stockTemplateCodec().write(w, t.stack());
        }
    }
}
