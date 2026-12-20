package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.wire.StockItemUseData.References;
import calcite.wire.StockItemUseData.Registry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Stored Minecraft combat descriptors. Nothing here applies them to simulation. */
public final class StockItemCombatData {
    public static final int LIMIT = 16;
    private StockItemCombatData() {}

    public record Reduction(float angle, References types, float base, float factor) {
        public static final Reduction DEFAULT = new Reduction(90F,null,0F,1F);
        public Reduction {
            if (!(angle > 0 && Float.isFinite(angle)) || !Float.isFinite(base) || !Float.isFinite(factor))
                throw new IllegalArgumentException("invalid stock shield reduction");
            checkTypes(types);
        }
        CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            putFloat(fields,"horizontal_blocking_angle",angle,90F);
            if (types != null) fields.put("type",types.saved());
            fields.put("base", new FloatTag(base));
            fields.put("factor", new FloatTag(factor));
            return new CompoundTag(fields);
        }
        static Reduction read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            return new Reduction(r.f32(),readTypes(items,r),r.f32(),r.f32());
        }
        void write(ScalarItemStacks items,PacketWriter w) throws ProtocolException {
            w.f32(angle);
            writeTypes(items,w,types);
            w.f32(base).f32(factor);
        }
    }

    public record ItemDamage(float threshold, float base, float factor) {
        public static final ItemDamage DEFAULT = new ItemDamage(1F,0F,1F);
        public ItemDamage {
            if (!nonnegative(threshold) || !Float.isFinite(base) || !Float.isFinite(factor))
                throw new IllegalArgumentException("invalid stock shield durability rule");
        }
        CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("threshold",new FloatTag(threshold));
            fields.put("base",new FloatTag(base));
            fields.put("factor",new FloatTag(factor));
            return new CompoundTag(fields);
        }
        static ItemDamage read(PacketReader r) throws ProtocolException { return new ItemDamage(r.f32(),r.f32(),r.f32()); }
        void write(PacketWriter w) { w.f32(threshold).f32(base).f32(factor); }
    }

    public record Shield(float delay, float cooldownScale, List<Reduction> reductions, ItemDamage itemDamage,
                         References bypass, String blockSound, String disabledSound) implements ScalarItemStacks.Value {
        public Shield {
            reductions = List.copyOf(reductions);
            Objects.requireNonNull(itemDamage);
            if (reductions.size() > LIMIT || !nonnegative(delay) || !nonnegative(cooldownScale))
                throw new IllegalArgumentException("invalid stock shield descriptor");
            checkTypes(bypass);
            soundId(blockSound);
            soundId(disabledSound);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            putFloat(fields,"block_delay_seconds",delay,0F);
            putFloat(fields,"disable_cooldown_scale",cooldownScale,1F);
            if (!reductions.equals(List.of(Reduction.DEFAULT)))
                fields.put("damage_reductions",
                        new ListTag(reductions.isEmpty() ? 0 : 10,reductions.stream().map(x -> (Tag)x.saved()).toList()));
            if (!itemDamage.equals(ItemDamage.DEFAULT)) fields.put("item_damage",itemDamage.saved());
            if (bypass != null) fields.put("bypassed_by",bypass.saved());
            putId(fields,"block_sound",blockSound);
            putId(fields,"disabled_sound",disabledSound);
            return new CompoundTag(fields);
        }
        static Shield read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            try {
                float delay = r.f32(), cooldown = r.f32();
                int count = r.count(LIMIT);
                var reductions = new ArrayList<Reduction>(count);
                for (int i = 0; i < count; i++) reductions.add(Reduction.read(items,r));
                return new Shield(delay,cooldown,reductions,ItemDamage.read(r),readTypes(items,r),
                        StockItemUseData.readSound(items,r),StockItemUseData.readSound(items,r));
            } catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock shield metadata"); }
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            w.f32(delay).f32(cooldownScale).varInt(reductions.size());
            for (Reduction reduction : reductions) reduction.write(items,w);
            itemDamage.write(w);
            writeTypes(items,w,bypass);
            StockItemUseData.writeSound(items,w,blockSound);
            StockItemUseData.writeSound(items,w,disabledSound);
        }
    }

    public record Condition(int ticks, float speed, float relativeSpeed) {
        public Condition {
            if (ticks < 0 || !Float.isFinite(speed) || !Float.isFinite(relativeSpeed))
                throw new IllegalArgumentException("invalid stock movement condition");
        }
        CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("max_duration_ticks",new IntTag(ticks));
            putFloat(fields,"min_speed",speed,0F);
            putFloat(fields,"min_relative_speed",relativeSpeed,0F);
            return new CompoundTag(fields);
        }
        static Condition read(PacketReader r) throws ProtocolException {
            return r.bool() ? new Condition(r.varInt(),r.f32(),r.f32()) : null;
        }
        static void write(PacketWriter w, Condition condition) {
            w.bool(condition != null);
            if (condition != null) w.varInt(condition.ticks()).f32(condition.speed()).f32(condition.relativeSpeed());
        }
    }

    public record Kinetic(int cooldown, int delay, Condition dismount, Condition knockback, Condition damage,
                          float forwardMovement, float damageMultiplier, String sound, String hitSound) implements ScalarItemStacks.Value {
        public Kinetic {
            if (cooldown < 0 || delay < 0 || !Float.isFinite(forwardMovement) || !Float.isFinite(damageMultiplier))
                throw new IllegalArgumentException("invalid stock kinetic metadata");
            soundId(sound); soundId(hitSound);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (cooldown != 10) fields.put("contact_cooldown_ticks",new IntTag(cooldown));
            if (delay != 0) fields.put("delay_ticks",new IntTag(delay));
            if (dismount != null) fields.put("dismount_conditions",dismount.saved());
            if (knockback != null) fields.put("knockback_conditions",knockback.saved());
            if (damage != null) fields.put("damage_conditions",damage.saved());
            putFloat(fields,"forward_movement",forwardMovement,0F);
            putFloat(fields,"damage_multiplier",damageMultiplier,1F);
            putId(fields,"sound",sound);
            putId(fields,"hit_sound",hitSound);
            return new CompoundTag(fields);
        }
        static Kinetic read(ScalarItemStacks items, PacketReader r) throws ProtocolException {
            try {
                return new Kinetic(r.varInt(),r.varInt(),Condition.read(r),Condition.read(r),Condition.read(r),
                        r.f32(),r.f32(),StockItemUseData.readSound(items,r),StockItemUseData.readSound(items,r));
            } catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock kinetic metadata"); }
        }
        void write(ScalarItemStacks items,PacketWriter w) throws ProtocolException {
            w.varInt(cooldown).varInt(delay);
            Condition.write(w,dismount);
            Condition.write(w,knockback);
            Condition.write(w,damage);
            w.f32(forwardMovement).f32(damageMultiplier);
            StockItemUseData.writeSound(items,w,sound);
            StockItemUseData.writeSound(items,w,hitSound);
        }
    }

    private static void putFloat(Map<String,Tag> fields,String key,float value,float fallback) {
        if (value != fallback) fields.put(key,new FloatTag(value));
    }
    private static void putId(Map<String,Tag> fields,String key,String value) {
        if (value != null) fields.put(key,new StringTag(value));
    }
    private static boolean nonnegative(float x) { return x >= 0 && Float.isFinite(x); }
    private static void checkTypes(References value) {
        if (value != null && value.registry() != Registry.DAMAGE) throw new IllegalArgumentException("not stock damage references");
    }
    private static void soundId(String value) {
        if (value != null && !ScalarItemStacks.stockModelId(value)) throw new IllegalArgumentException("invalid stock sound key");
    }
    private static References readTypes(ScalarItemStacks items,PacketReader r) throws ProtocolException {
        return r.bool() ? References.read(items,r,Registry.DAMAGE) : null;
    }
    private static void writeTypes(ScalarItemStacks items,PacketWriter w,References refs) throws ProtocolException {
        w.bool(refs != null);
        if (refs != null) refs.write(items,w);
    }

    static Shield shieldDefault(int item) {
        return item == 1471 ? new Shield(0.25F,1F,List.of(Reduction.DEFAULT),new ItemDamage(3F,1F,1F),
                new References(Registry.DAMAGE,"minecraft:bypasses_shield",List.of()),
                "minecraft:item.shield.block","minecraft:item.shield.break") : null;
    }

    static Kinetic kineticDefault(int item) {
        return switch (item) {
            case 1472 -> stock(15,100,14,200,300,0.7F,true);
            case 1473 -> stock(14,90,13,180,275,0.82F,false);
            case 1474 -> stock(13,80,12,165,250,0.82F,false);
            case 1475 -> stock(12,50,11,135,225,0.95F,false);
            case 1476 -> stock(14,70,13,170,275,0.7F,false);
            case 1477 -> stock(10,60,10,130,200,1.075F,false);
            case 1478 -> stock(8,50,9,110,175,1.2F,false);
            default -> null;
        };
    }
    private static Kinetic stock(int delay,int dismount,float speed,int knockback,int damage,float multiplier,boolean wooden) {
        String sound = wooden ? "minecraft:item.spear_wood" : "minecraft:item.spear";
        return new Kinetic(10,delay,new Condition(dismount,speed,0F),new Condition(knockback,5.1F,0F),
                new Condition(damage,0F,4.6F),0.38F,multiplier,sound + ".use",sound + ".hit");
    }
}
