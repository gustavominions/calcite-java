package calcite.wire;

import java.util.List;

/** Detached item tuning data. These values do not implement item use. */
public final class StockItemTuning {
    private StockItemTuning() {}

    private static final List<String> DAMAGE_TYPES = List.of(
        "arrow", "bad_respawn_point", "cactus", "campfire", "cramming", "dragon_breath", "drown", "dry_out",
        "ender_pearl", "explosion", "fall", "falling_anvil", "falling_block", "falling_stalactite", "fireball",
        "fireworks", "fly_into_wall", "freeze", "generic", "generic_kill", "hot_floor", "in_fire", "in_wall",
        "indirect_magic", "lava", "lightning_bolt", "mace_smash", "magic", "mob_attack", "mob_attack_no_aggro",
        "mob_projectile", "on_fire", "out_of_world", "outside_border", "player_attack", "player_explosion",
        "sonic_boom", "spear", "spit", "stalagmite", "starve", "sting", "sulfur_cube_hot", "sweet_berry_bush",
        "thorns", "thrown", "trident", "unattributed_fireball", "wind_charge", "wither", "wither_skull");

    public record DamageType(int id) implements ScalarItemStacks.Value {
        public DamageType {
            if (id < 0 || id >= DAMAGE_TYPES.size()) throw new IllegalArgumentException("unknown stock damage type");
        }
        public String name() { return "minecraft:" + DAMAGE_TYPES.get(id); }
        public static DamageType parse(String key) {
            if (key.startsWith("minecraft:")) key = key.substring(10);
            int id = DAMAGE_TYPES.indexOf(key);
            return id < 0 ? null : new DamageType(id);
        }
        static DamageType read(PacketReader r) throws ProtocolException {
            int id = r.varInt();
            if (id < 0 || id >= DAMAGE_TYPES.size()) throw new ProtocolException("unknown stock damage type");
            return new DamageType(id);
        }
    }
    public record Charge(float value) implements ScalarItemStacks.Value {
        public Charge {
            if (!unitFloat(value)) throw new IllegalArgumentException("stock minimum charge outside bounds");
        }
        static Charge read(PacketReader r) throws ProtocolException {
            float value = r.f32();
            if (!unitFloat(value)) throw new ProtocolException("stock minimum charge outside bounds");
            return new Charge(value);
        }
    }
    public record UseEffects(boolean sprint, boolean vibrations, float speed) implements ScalarItemStacks.Value {
        public static final UseEffects DEFAULT = new UseEffects(false, true, 0.2F);
        public UseEffects {
            if (!unitFloat(speed)) throw new IllegalArgumentException("stock use speed outside bounds");
        }
        static UseEffects read(PacketReader r) throws ProtocolException {
            boolean sprint = r.bool(), vibrations = r.bool();
            float speed = r.f32();
            if (!unitFloat(speed)) throw new ProtocolException("stock use speed outside bounds");
            return new UseEffects(sprint, vibrations, speed);
        }
    }
    static boolean unitFloat(float value) { return value >= 0 && value <= 1; }
}
