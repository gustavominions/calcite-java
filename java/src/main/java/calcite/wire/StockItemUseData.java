package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Passive item-use descriptors. The detached codec never executes or grants these actions. */
public final class StockItemUseData {
    private static final int MAX_REFERENCES = 32, ID_LIMIT = 256;
    private StockItemUseData() {}

    public sealed interface Descriptor extends ScalarItemStacks.Value
            permits Cooldown, Weapon, Range, Enchantable, VillagerFood, Piercing, Repairable, Resistant {
        CompoundTag saved();
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException;
    }

    public record Cooldown(float seconds, String group) implements Descriptor {
        public Cooldown {
            if (!(seconds > 0 && Float.isFinite(seconds)) || group != null && !ScalarItemStacks.stockModelId(group))
                throw new IllegalArgumentException("invalid stock cooldown");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("seconds", new FloatTag(seconds));
            if (group != null) fields.put("cooldown_group", new StringTag(group));
            return new CompoundTag(fields);
        }
        public void write(ScalarItemStacks items, PacketWriter w) {
            w.f32(seconds).bool(group != null);
            if (group != null) w.string(group, ID_LIMIT);
        }
    }
    public record Weapon(int damage, float disableSeconds) implements Descriptor {
        public Weapon {
            if (damage < 0 || !(disableSeconds >= 0 && Float.isFinite(disableSeconds)))
                throw new IllegalArgumentException("invalid stock weapon metadata");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (damage != 1) fields.put("item_damage_per_attack", new IntTag(damage));
            if (disableSeconds != 0F) fields.put("disable_blocking_for_seconds", new FloatTag(disableSeconds));
            return new CompoundTag(fields);
        }
        public void write(ScalarItemStacks items, PacketWriter w) { w.varInt(damage).f32(disableSeconds); }
    }
    public record Range(float minReach, float maxReach, float minCreative, float maxCreative, float margin, float mobFactor)
            implements Descriptor {
        public Range {
            if (!(within(minReach,64) && within(maxReach,64) && within(minCreative,64)
                    && within(maxCreative,64) && within(margin,1) && within(mobFactor,2)))
                throw new IllegalArgumentException("stock item reach outside bounds");
        }
        public CompoundTag saved() {
            var out = new HashMap<String,Tag>();
            put(out, "min_reach", minReach, 0F);
            put(out, "max_reach", maxReach, 3F);
            put(out, "min_creative_reach", minCreative, 0F);
            put(out, "max_creative_reach", maxCreative, 5F);
            put(out, "hitbox_margin", margin, 0.3F);
            put(out, "mob_factor", mobFactor, 1F);
            return new CompoundTag(out);
        }
        public void write(ScalarItemStacks items, PacketWriter w) {
            w.f32(minReach).f32(maxReach).f32(minCreative).f32(maxCreative).f32(margin).f32(mobFactor);
        }
        private static void put(Map<String,Tag> fields,String key,float value,float fallback) {
            if (value != fallback) fields.put(key,new FloatTag(value));
        }
    }
    public record Enchantable(int value) implements Descriptor {
        public Enchantable { if (value < 1) throw new IllegalArgumentException("invalid stock enchantable value"); }
        public CompoundTag saved() { return new CompoundTag(Map.of("value", new IntTag(value))); }
        public void write(ScalarItemStacks items, PacketWriter w) { w.varInt(value); }
    }
    public record VillagerFood(int nutrition) implements Descriptor {
        public VillagerFood { if (nutrition < 1) throw new IllegalArgumentException("invalid stock villager nutrition"); }
        public CompoundTag saved() { return new CompoundTag(Map.of("nutrition", new IntTag(nutrition))); }
        public void write(ScalarItemStacks items, PacketWriter w) { w.varInt(nutrition); }
    }
    public record Piercing(boolean knocksBack, boolean dismounts, String sound, String hitSound) implements Descriptor {
        public Piercing {
            if (sound != null && !ScalarItemStacks.stockModelId(sound) || hitSound != null && !ScalarItemStacks.stockModelId(hitSound))
                throw new IllegalArgumentException("invalid stock sound");
        }
        public CompoundTag saved() {
            var out = new HashMap<String,Tag>();
            if (!knocksBack) out.put("deals_knockback", new ByteTag((byte)0));
            if (dismounts) out.put("dismounts", new ByteTag((byte)1));
            if (sound != null) out.put("sound", new StringTag(sound));
            if (hitSound != null) out.put("hit_sound", new StringTag(hitSound));
            return new CompoundTag(out);
        }
        public void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            w.bool(knocksBack).bool(dismounts);
            writeSound(items, w, sound);
            writeSound(items, w, hitSound);
        }
    }

    public enum Registry { ITEMS, DAMAGE, BLOCKS, ENTITIES, BANNERS }
    public record References(Registry registry, String tag, List<String> names) {
        public References {
            Objects.requireNonNull(registry);
            names = List.copyOf(names);
            if (names.size() > MAX_REFERENCES || names.stream().anyMatch(n -> !ScalarItemStacks.stockModelId(n))
                    || tag != null && (!names.isEmpty() || !StockTags.allowed(registry, tag)))
                throw new IllegalArgumentException("stock item descriptor references outside bounds");
        }
        public Tag saved() {
            if (tag != null) return new StringTag("#" + tag);
            if (names.size() == 1) return new StringTag(names.getFirst());
            return new ListTag(names.isEmpty() ? 0 : 8, names.stream().map(n -> (Tag)new StringTag(n)).toList());
        }
        void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException {
            if (tag != null) { w.varInt(0).string(tag, ID_LIMIT); return; }
            w.varInt(1 + names.size());
            for (String name : names) {
                int id = referenceId(items, registry, name);
                if (id < 0) throw new ProtocolException("unknown stock item descriptor reference");
                w.varInt(id);
            }
        }
        static References read(ScalarItemStacks items, PacketReader r, Registry registry) throws ProtocolException {
            int count = StockItemWireDiagnostic.varInt(r);
            if (count < 0) throw StockItemWireDiagnostic.failure(
                    "java.lang.IllegalArgumentException: Illegal Capacity: " + ((long) count - 1));
            if (count > MAX_REFERENCES + 1) throw new ProtocolException("stock item descriptor reference count outside bounds");
            if (count == 0) {
                String tag = r.string(ID_LIMIT);
                if (tag.indexOf(':') < 0) tag = "minecraft:" + tag;
                else if (tag.startsWith(":")) tag = "minecraft" + tag;
                if (!ScalarItemStacks.stockModelId(tag)) throw new ProtocolException("invalid stock item descriptor tag");
                if (!StockTags.allowed(registry, tag)) throw StockItemWireDiagnostic.failure(
                        "java.util.NoSuchElementException: No value present");
                return new References(registry, tag, List.of());
            }
            var names = new ArrayList<String>(count - 1);
            for (int i = 1; i < count; i++) {
                int id = StockItemWireDiagnostic.varInt(r);
                if (id < 0) throw StockItemWireDiagnostic.unknownId(id);
                names.add(switch (registry) {
                    case ITEMS -> {
                        if (id >= items.itemCount()) throw StockItemWireDiagnostic.unknownId(id);
                        yield items.item(id).key();
                    }
                    case DAMAGE -> {
                        try { yield new StockItemTuning.DamageType(id).name(); }
                        catch (IllegalArgumentException invalid) { throw StockItemWireDiagnostic.unknownId(id); }
                    }
                    case BLOCKS -> {
                        var blocks = VanillaWorldRegistries.v26_4_1();
                        if (id >= blocks.blockTypeCount()) throw StockItemWireDiagnostic.unknownId(id);
                        yield blocks.blockName(id);
                    }
                    case BANNERS -> {
                        try { yield new StockItemOrnaments.Named(StockItemOrnaments.Registry.BANNER, id).name(); }
                        catch (IllegalArgumentException invalid) { throw StockItemWireDiagnostic.unknownId(id); }
                    }
                    case ENTITIES -> {
                        if (id >= EntityNames.NAMES.size()) throw StockItemWireDiagnostic.unknownId(id);
                        yield EntityNames.NAMES.get(id);
                    }
                });
            }
            return new References(registry, null, names);
        }
    }
    public record Repairable(References items) implements Descriptor {
        public Repairable { if (items.registry() != Registry.ITEMS) throw new IllegalArgumentException("not stock item references"); }
        public CompoundTag saved() { return new CompoundTag(Map.of("items", items.saved())); }
        public void write(ScalarItemStacks registry, PacketWriter w) throws ProtocolException { items.write(registry, w); }
    }
    public record Resistant(References types) implements Descriptor {
        public Resistant { if (types.registry() != Registry.DAMAGE) throw new IllegalArgumentException("not stock damage type references"); }
        public CompoundTag saved() { return new CompoundTag(Map.of("types", types.saved())); }
        public void write(ScalarItemStacks items, PacketWriter w) throws ProtocolException { types.write(items, w); }
    }

    public static int referenceId(ScalarItemStacks items, Registry registry, String name) {
        return switch (registry) {
            case DAMAGE -> {
                var found = StockItemTuning.DamageType.parse(name);
                yield found == null ? -1 : found.id();
            }
            case ITEMS -> items.stockItemId(name);
            case BLOCKS -> VanillaWorldRegistries.v26_4_1().blockTypeId(name);
            case ENTITIES -> EntityNames.NAMES.indexOf(name);
            case BANNERS -> {
                var entry = StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.BANNER, name);
                yield entry == null ? -1 : entry.index();
            }
        };
    }
    static Descriptor read(ScalarItemStacks items, PacketReader r, ScalarItemStacks.Component key) throws ProtocolException {
        try {
            return switch (key) {
                case USE_COOLDOWN -> new Cooldown(r.f32(), r.bool() ? r.string(ID_LIMIT) : null);
                case WEAPON -> new Weapon(r.varInt(), r.f32());
                case ATTACK_RANGE -> new Range(r.f32(), r.f32(), r.f32(), r.f32(), r.f32(), r.f32());
                case ENCHANTABLE -> new Enchantable(r.varInt());
                case VILLAGER_FOOD -> new VillagerFood(r.varInt());
                case PIERCING_WEAPON -> new Piercing(r.bool(), r.bool(), readSound(items,r), readSound(items,r));
                case REPAIRABLE -> new Repairable(References.read(items,r,Registry.ITEMS));
                case DAMAGE_RESISTANT -> new Resistant(References.read(items,r,Registry.DAMAGE));
                default -> throw new IllegalStateException();
            };
        } catch (IllegalArgumentException invalid) {
            throw new ProtocolException("invalid stock item-use descriptor");
        }
    }

    static String readSound(ScalarItemStacks items, PacketReader r) throws ProtocolException {
        if (!r.bool()) return null;
        int holder = r.varInt();
        if (holder <= 0) throw new ProtocolException("only named stock sounds are projected");
        try { return items.stockBreakSoundName(holder - 1); }
        catch (IndexOutOfBoundsException invalid) { throw new ProtocolException("unknown stock sound"); }
    }
    static void writeSound(ScalarItemStacks items, PacketWriter w, String sound) throws ProtocolException {
        w.bool(sound != null);
        if (sound == null) return;
        int id = items.stockSoundId(sound);
        if (id < 0) throw new ProtocolException("unknown stock sound");
        w.varInt(id + 1);
    }
    private static boolean within(float value, float max) { return value >= 0 && value <= max; }

    static String entityReferenceName(int id) {
        return id < 0 || id >= EntityNames.NAMES.size() ? null : EntityNames.NAMES.get(id);
    }

    static int entityReferenceId(String name) { return EntityNames.NAMES.indexOf(name); }

    private static final class EntityNames {
        private static final List<String> NAMES = load();
        private static List<String> load() {
            var names = new ArrayList<String>();
            try (var in = StockItemUseData.class.getResourceAsStream("/calcite/wire/stock-item-entities-26.4.1.txt");
                 var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.US_ASCII))) {
                for (String row; (row = reader.readLine()) != null;) {
                    if (names.size() > 200 || !ScalarItemStacks.stockModelId(row) || names.contains(row))
                        throw new IOException("invalid stock entity holder");
                    names.add(row);
                }
                if (names.size() != 163) throw new IOException("invalid stock entity holder count");
                return List.copyOf(names);
            } catch (IOException invalid) {
                throw new IllegalStateException("cannot load stock entity holders", invalid);
            }
        }
    }

    private static final class StockTags {
        private static final Map<Registry,Set<String>> TAGS = load();
        static boolean allowed(Registry registry,String name) { return TAGS.get(registry).contains(name); }
        private static Map<Registry,Set<String>> load() {
            var staged = new java.util.EnumMap<Registry,Set<String>>(Registry.class);
            for (var type : Registry.values()) staged.put(type, new HashSet<>());
            try (var in = StockItemUseData.class.getResourceAsStream("/calcite/wire/stock-item-use-tags-26.4.1.tsv");
                 var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.US_ASCII))) {
                for (String row; (row = reader.readLine()) != null;) {
                    String[] f = row.split("\t", -1);
                    if (f.length != 2 || !ScalarItemStacks.stockModelId(f[1])) throw new IOException("invalid pinned stock holder tag");
                    if (!staged.get(Registry.valueOf(f[0])).add(f[1])) throw new IOException("duplicate stock holder tag");
                }
            } catch (IOException | IllegalArgumentException invalid) {
                throw new IllegalStateException("cannot load pinned stock holder tags", invalid);
            }
            staged.replaceAll((type, values) -> Set.copyOf(values));
            return Map.copyOf(staged);
        }
    }

    static void addDefaults(int item, Map<ScalarItemStacks.Component,ScalarItemStacks.Value> defaults) {
        switch (item) {
            case 1289, 1459 -> defaults.put(ScalarItemStacks.Component.USE_COOLDOWN,
                    new Cooldown(1.0F,null));
            case 1395 -> defaults.put(ScalarItemStacks.Component.USE_COOLDOWN,
                    new Cooldown(0.5F,null));
        }
        switch (item) {
            case 1048, 1053, 1058, 1063, 1068, 1073, 1078, 1399, 1472, 1473, 1474, 1475, 1476, 1477, 1478, 1509 -> defaults.put(ScalarItemStacks.Component.WEAPON,
                    new Weapon(1,0.0F));
            case 1049, 1050, 1052, 1054, 1055, 1057, 1059, 1060, 1062, 1064,
                    1065, 1067, 1069, 1070, 1072, 1074, 1075, 1077, 1079, 1080, 1082 -> defaults.put(ScalarItemStacks.Component.WEAPON,
                    new Weapon(2,0.0F));
            case 1051, 1056, 1061, 1066, 1071, 1076, 1081 -> defaults.put(ScalarItemStacks.Component.WEAPON,
                    new Weapon(2,5.0F));
        }
        switch (item) {
            case 1472, 1473, 1474, 1475, 1476, 1477, 1478 -> defaults.put(ScalarItemStacks.Component.ATTACK_RANGE,
                    new Range(2.0F,4.5F,2.0F,6.5F,0.125F,0.5F));
        }
        switch (item) {
            case 1024, 1103, 1104, 1105, 1106 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(9));
            case 1031, 1170, 1210, 1509, 1517 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(1));
            case 1048, 1049, 1050, 1051, 1052, 1078, 1079, 1080, 1081, 1082,
                    1091, 1092, 1093, 1094, 1115, 1116, 1117, 1118, 1399, 1472, 1478 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(15));
            case 1053, 1054, 1055, 1056, 1057, 1474 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(13));
            case 1058, 1059, 1060, 1061, 1062, 1473 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(5));
            case 1063, 1064, 1065, 1066, 1067, 1476 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(22));
            case 1068, 1069, 1070, 1071, 1072, 1475 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(14));
            case 1073, 1074, 1075, 1076, 1077, 1107, 1108, 1109, 1110, 1477 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(10));
            case 1095, 1096, 1097, 1098 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(8));
            case 1099, 1100, 1101, 1102 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(12));
            case 1111, 1112, 1113, 1114 -> defaults.put(ScalarItemStacks.Component.ENCHANTABLE,
                    new Enchantable(25));
        }
        switch (item) {
            case 1090 -> defaults.put(ScalarItemStacks.Component.VILLAGER_FOOD,
                    new VillagerFood(4));
            case 1403, 1404, 1463 -> defaults.put(ScalarItemStacks.Component.VILLAGER_FOOD,
                    new VillagerFood(1));
        }
        switch (item) {
            case 1472 -> defaults.put(ScalarItemStacks.Component.PIERCING_WEAPON,
                    new Piercing(true,false,"minecraft:item.spear_wood.attack","minecraft:item.spear_wood.hit"));
            case 1473, 1474, 1475, 1476, 1477, 1478 -> defaults.put(ScalarItemStacks.Component.PIERCING_WEAPON,
                    new Piercing(true,false,"minecraft:item.spear.attack","minecraft:item.spear.hit"));
        }
        switch (item) {
            case 997 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,null,List.of("minecraft:phantom_membrane"))));
            case 1024 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_turtle_helmet",List.of())));
            case 1027 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_wolf_armor",List.of())));
            case 1048, 1049, 1050, 1051, 1052, 1471, 1472 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:wooden_tool_materials",List.of())));
            case 1053, 1054, 1055, 1056, 1057, 1474 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:copper_tool_materials",List.of())));
            case 1058, 1059, 1060, 1061, 1062, 1473 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:stone_tool_materials",List.of())));
            case 1063, 1064, 1065, 1066, 1067, 1476 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:gold_tool_materials",List.of())));
            case 1068, 1069, 1070, 1071, 1072, 1475 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:iron_tool_materials",List.of())));
            case 1073, 1074, 1075, 1076, 1077, 1477 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:diamond_tool_materials",List.of())));
            case 1078, 1079, 1080, 1081, 1082, 1478 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:netherite_tool_materials",List.of())));
            case 1091, 1092, 1093, 1094 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_leather_armor",List.of())));
            case 1095, 1096, 1097, 1098 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_copper_armor",List.of())));
            case 1099, 1100, 1101, 1102 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_chain_armor",List.of())));
            case 1103, 1104, 1105, 1106 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_iron_armor",List.of())));
            case 1107, 1108, 1109, 1110 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_diamond_armor",List.of())));
            case 1111, 1112, 1113, 1114 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_gold_armor",List.of())));
            case 1115, 1116, 1117, 1118 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,"minecraft:repairs_netherite_armor",List.of())));
            case 1399 -> defaults.put(ScalarItemStacks.Component.REPAIRABLE,
                    new Repairable(new References(Registry.ITEMS,null,List.of("minecraft:breeze_rod"))));
        }
        switch (item) {
            case 123, 142, 1046, 1047, 1078, 1079, 1080, 1081, 1082, 1115, 1116, 1117, 1118, 1435, 1478, 1514 -> defaults.put(ScalarItemStacks.Component.DAMAGE_RESISTANT,
                    new Resistant(new References(Registry.DAMAGE,"minecraft:is_fire",List.of())));
            case 1416 -> defaults.put(ScalarItemStacks.Component.DAMAGE_RESISTANT,
                    new Resistant(new References(Registry.DAMAGE,"minecraft:is_explosion",List.of())));
        }
    }
}
