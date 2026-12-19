package calcite.world;

// UUID migrations from pinned Calcite datafix/older.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** The 2511, 2514 and 2516 UUID stages for already typed entity records. */
public final class HistoricalEntityUuids {
    private static final Set<String> HORSES = Set.of("donkey", "horse", "llama", "mule", "skeleton_horse", "trader_llama", "zombie_horse");
    private static final Set<String> TAMEABLE = Set.of("cat", "parrot", "wolf");
    private static final Set<String> ANIMALS = Set.of("bee", "chicken", "cow", "fox", "mooshroom", "ocelot", "panda", "pig", "polar_bear", "rabbit", "sheep", "turtle", "hoglin");
    private static final Set<String> MOBS = Set.of("bat", "blaze", "cave_spider", "cod", "creeper", "dolphin", "drowned",
            "elder_guardian", "ender_dragon", "enderman", "endermite", "evoker", "ghast", "giant", "guardian", "husk",
            "illusioner", "magma_cube", "pufferfish", "zombified_piglin", "salmon", "shulker", "silverfish", "skeleton",
            "slime", "snow_golem", "spider", "squid", "stray", "tropical_fish", "vex", "villager", "iron_golem",
            "vindicator", "pillager", "wandering_trader", "witch", "wither", "wither_skeleton", "zombie", "zombie_villager",
            "phantom", "ravager", "piglin");
    private static final Set<String> PROJECTILES = Set.of("arrow", "dragon_fireball", "firework_rocket", "fireball",
            "llama_spit", "small_fireball", "snowball", "spectral_arrow", "egg", "ender_pearl", "experience_bottle",
            "potion", "trident", "wither_skull");
    private static final Set<String> THROWABLE = Set.of("egg", "ender_pearl", "experience_bottle", "snowball", "potion");
    private static final Set<String> ARROWS = Set.of("arrow", "spectral_arrow", "trident");

    private HistoricalEntityUuids() {}

    /**
     * Applies the UUID stages to an entity chunk and its passengers. The caller supplies the
     * source schema's recognized entity IDs. The chunk version remains unchanged because
     * other entity and item stages may still be needed.
     */
    public static CompoundTag chunk(CompoundTag root, int from, int to, Predicate<String> typedId) {
        if (from >= 2516 || to < 2511 || !(root.children().get("Entities") instanceof ListTag entities)) return root;
        for (Tag item : ChunkSidecarNbt.elements(entities)) {
            if (!(item instanceof CompoundTag entity) || !recognized(entity, typedId)) return root;
        }
        Tag fixed = ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(entities).stream()
                .map(item -> tree(item, from, to, typedId, 0)).toList());
        var fields = new LinkedHashMap<>(root.children());
        fields.put("Entities", fixed);
        return new CompoundTag(fields);
    }

    private static boolean recognized(CompoundTag entity, Predicate<String> typedId) {
        return entity.children().get("id") instanceof StringTag id && typedId.test(id.value());
    }

    private static Tag tree(Tag raw, int from, int to, Predicate<String> typedId, int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag entity) || !recognized(entity, typedId)) return raw;
        String id = ((StringTag)entity.children().get("id")).value();
        CompoundTag fixed = entity(entity, id, from, to);
        if (!(fixed.children().get("Passengers") instanceof ListTag passengers)) return fixed;
        var fields = new LinkedHashMap<>(fixed.children());
        fields.put("Passengers", ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(passengers).stream()
                .map(item -> tree(item, from, to, typedId, depth + 1)).toList()));
        return new CompoundTag(fields);
    }

    /** Applies only the named UUID stages; callers must run other schema fixes separately. */
    public static CompoundTag entity(CompoundTag input, String id, int from, int to) {
        if (!id.startsWith("minecraft:")) return input;
        String kind = id.substring("minecraft:".length());
        var fields = new LinkedHashMap<>(input.children());
        if (from < 2511 && to >= 2511) projectile(fields, kind);
        if (from < 2514 && to >= 2514) {
            pair(fields, "UUID", "UUID");
            boolean tameable = HORSES.contains(kind) || TAMEABLE.contains(kind);
            if (tameable || ANIMALS.contains(kind) || MOBS.contains(kind) || kind.equals("armor_stand")) {
                modifiers(fields, "Attributes");
                if (!kind.equals("armor_stand")) nestedPair(fields, "Leash", "UUID", "UUID");
            }
            if (tameable || ANIMALS.contains(kind)) pair(fields, "LoveCause", "LoveCause");
            if (tameable) stringUuid(fields, "OwnerUUID", "Owner");
            else if (PROJECTILES.contains(kind)) move(fields, "OwnerUUID", "Owner");
            if (kind.equals("bee") || kind.equals("zombified_piglin")) stringUuid(fields, "HurtBy", "HurtBy");
            else if (kind.equals("fox")) mapList(fields, "TrustedUUIDs", "Trusted", item -> ml(item, "M", "L"));
            else if (kind.equals("item")) {
                replaceMl(fields, "Owner", "Owner");
                replaceMl(fields, "Thrower", "Thrower");
            } else if (kind.equals("shulker_bullet")) {
                replaceMl(fields, "Owner", "Owner");
                replaceMl(fields, "Target", "Target");
            } else if (kind.equals("area_effect_cloud") || kind.equals("evoker_fangs")) {
                pair(fields, "OwnerUUID", "Owner");
            } else if (kind.equals("zombie_villager")) pair(fields, "ConversionPlayer", "ConversionPlayer");
            else if (kind.equals("piglin")) {
                if (fields.get("Brain") instanceof CompoundTag brain && brain.children().get("memories") instanceof CompoundTag memories) {
                    var b = new LinkedHashMap<>(brain.children());
                    var m = new LinkedHashMap<>(memories.children());
                    if (m.get("minecraft:angry_at") instanceof CompoundTag angry) {
                        var a = new LinkedHashMap<>(angry.children());
                        stringUuid(a, "value", "value");
                        m.put("minecraft:angry_at", new CompoundTag(a));
                    }
                    b.put("memories", new CompoundTag(m));
                    fields.put("Brain", new CompoundTag(b));
                }
            }
        }
        if (from < 2516 && to >= 2516 && (kind.equals("villager") || kind.equals("zombie_villager"))
                && ChunkSidecarNbt.elements(fields.get("Gossips")) != null) {
            mapList(fields, "Gossips", "Gossips", item -> {
                if (!(item instanceof CompoundTag c)) return item;
                var row = new LinkedHashMap<>(c.children());
                pair(row, "Target", "Target");
                return new CompoundTag(row);
            });
        }
        return fields.equals(input.children()) ? input : new CompoundTag(fields);
    }

    /** PlayerUUIDFix at 2514. */
    public static CompoundTag player(CompoundTag input, int from, int to) {
        if (from >= 2514 || to < 2514) return input;
        var fields = new LinkedHashMap<>(input.children());
        nestedPair(fields, "RootVehicle", "Attach", "Attach");
        modifiers(fields, "Attributes");
        pair(fields, "UUID", "UUID");
        return fields.equals(input.children()) ? input : new CompoundTag(fields);
    }

    /** BlockEntityUUIDFix at 2514. */
    public static CompoundTag block(CompoundTag input, String id, int from, int to) {
        if (from >= 2514 || to < 2514) return input;
        var fields = new LinkedHashMap<>(input.children());
        if (id.equals("minecraft:conduit")) replaceMl(fields, "target_uuid", "Target");
        if (id.equals("minecraft:skull") && fields.containsKey("Owner")) {
            move(fields, "Owner", "SkullOwner");
            if (fields.get("SkullOwner") instanceof CompoundTag owner) {
                var map = new LinkedHashMap<>(owner.children());
                stringUuid(map, "Id", "Id");
                fields.put("SkullOwner", new CompoundTag(map));
            }
        }
        return fields.equals(input.children()) ? input : new CompoundTag(fields);
    }

    /** Item tag as read before the components conversion, at 2514. */
    public static CompoundTag itemTag(CompoundTag input, String id, int from, int to) {
        if (from >= 2514 || to < 2514) return input;
        var fields = new LinkedHashMap<>(input.children());
        mapList(fields, "AttributeModifiers", "AttributeModifiers", modifier -> {
            if (!(modifier instanceof CompoundTag m)) return modifier;
            var value = new LinkedHashMap<>(m.children());
            pair(value, "UUID", "UUID");
            return new CompoundTag(value);
        });
        if (id.equals("minecraft:player_head") && fields.get("SkullOwner") instanceof CompoundTag owner) {
            var value = new LinkedHashMap<>(owner.children());
            stringUuid(value, "Id", "Id");
            fields.put("SkullOwner", new CompoundTag(value));
        }
        return fields.equals(input.children()) ? input : new CompoundTag(fields);
    }

    private static void projectile(Map<String,Tag> fields, String kind) {
        long most, least;
        if (THROWABLE.contains(kind)) {
            Tag owner = fields.remove("owner");
            most = number(owner, "M"); least = number(owner, "L");
        } else if (kind.equals("llama_spit")) {
            Tag owner = fields.remove("Owner");
            most = number(owner, "OwnerUUIDMost"); least = number(owner, "OwnerUUIDLeast");
        } else if (ARROWS.contains(kind)) {
            most = number(fields.remove("OwnerUUIDMost")); least = number(fields.remove("OwnerUUIDLeast"));
        } else return;
        if (most != 0 && least != 0) fields.put("OwnerUUID", ints(most, least));
    }

    private static void modifiers(Map<String,Tag> fields, String key) {
        mapList(fields, key, key, attribute -> {
            if (!(attribute instanceof CompoundTag c)) return attribute;
            var a = new LinkedHashMap<>(c.children());
            mapList(a, "Modifiers", "Modifiers", modifier -> {
                if (!(modifier instanceof CompoundTag m)) return modifier;
                var value = new LinkedHashMap<>(m.children());
                pair(value, "UUID", "UUID");
                return new CompoundTag(value);
            });
            return new CompoundTag(a);
        });
    }

    private static void mapList(Map<String,Tag> fields, String from, String to, java.util.function.UnaryOperator<Tag> fix) {
        if (!fields.containsKey(from)) return;
        Tag old = fields.remove(from);
        var entries = ChunkSidecarNbt.elements(old);
        fields.put(to, ChunkSidecarNbt.mixedList(entries == null ? java.util.List.of() : entries.stream().map(fix).toList()));
    }

    private static void nestedPair(Map<String,Tag> fields, String field, String prefix, String target) {
        nestedPair(fields, field, prefix + "Most", prefix + "Least", target);
    }

    private static void nestedPair(Map<String,Tag> fields, String field, String most, String least, String target) {
        if (!(fields.get(field) instanceof CompoundTag nested)) return;
        var value = new LinkedHashMap<>(nested.children());
        long high = number(value.get(most)), low = number(value.get(least));
        if (high != 0 && low != 0) {
            value.remove(most); value.remove(least);
            if (field.equals(target)) { fields.put(field, ints(high, low)); return; }
            value.put(target, ints(high, low));
        }
        fields.put(field, new CompoundTag(value));
    }

    private static void pair(Map<String,Tag> fields, String prefix, String target) {
        long high = number(fields.get(prefix + "Most")), low = number(fields.get(prefix + "Least"));
        if (high == 0 || low == 0) return;
        fields.remove(prefix + "Most"); fields.remove(prefix + "Least");
        fields.put(target, ints(high, low));
    }

    private static Tag ml(Tag tag, String high, String low) {
        long most = number(tag, high), least = number(tag, low);
        return most == 0 || least == 0 ? tag : ints(most, least);
    }

    private static void replaceMl(Map<String,Tag> fields, String field, String target) {
        Tag old = fields.get(field);
        Tag fixed = ml(old, "M", "L");
        if (fixed != old) {
            fields.remove(field);
            fields.put(target, fixed);
        }
    }

    private static void stringUuid(Map<String,Tag> fields, String from, String to) {
        if (!(fields.get(from) instanceof StringTag text)) return;
        try {
            UUID id = UUID.fromString(text.value());
            fields.remove(from);
            fields.put(to, ints(id.getMostSignificantBits(), id.getLeastSignificantBits()));
        } catch (IllegalArgumentException ignored) { }
    }

    private static long number(Tag tag, String field) {
        return tag instanceof CompoundTag c ? number(c.children().get(field)) : 0;
    }

    private static long number(Tag tag) {
        Number value = ChunkSidecarNbt.number(tag);
        return value == null ? 0 : value.longValue();
    }

    private static IntArrayTag ints(long high, long low) {
        return new IntArrayTag(new int[]{(int)(high >>> 32), (int)high, (int)(low >>> 32), (int)low});
    }

    private static void move(Map<String,Tag> fields, String from, String to) {
        Tag value = fields.remove(from);
        if (value != null) fields.put(to, value);
    }
}
