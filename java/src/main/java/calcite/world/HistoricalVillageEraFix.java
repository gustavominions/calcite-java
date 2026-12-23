package calcite.world;

// Selected typed stages from pinned Calcite datafix/{older,fixes}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Selected 1904–2537 entity, player, block-entity and item-tag rules.
 * These are field stages, not a complete upgrade of a save or its nested items.
 * The caller supplies records of the indicated type and retains the source version.
 */
public final class HistoricalVillageEraFix {
    private HistoricalVillageEraFix() {}

    private static void range(int from, int to) {
        if (from < 1519 || to > 2537 || to < from)
            throw new IllegalArgumentException("outside the village-era field stages");
    }

    private static boolean crosses(int from, int to, int step) {
        return from < step && to >= step;
    }

    private static int integer(Tag tag, int fallback) {
        Number n = ChunkSidecarNbt.number(tag);
        return n == null ? fallback : n.intValue();
    }

    private static String string(Tag tag, String fallback) {
        return tag instanceof StringTag s ? s.value() : fallback;
    }

    private static String id(String value) {
        if (value.startsWith(":")) return "minecraft" + value;
        return value.indexOf(':') < 0 ? "minecraft:" + value : value;
    }

    /** Apply the selected rules to one entity and its typed passengers. */
    public static Tag entity(Tag input, int from, int to) {
        range(from, to);
        return entity(input, from, to, 0);
    }

    private static Tag entity(Tag input, int from, int to, int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(input instanceof CompoundTag entity) || !(entity.children().get("id") instanceof StringTag rawId))
            return input;
        String kind = id(rawId.value());
        if (!HistoricalEntityIds.ALL.contains(kind) && !(Set.of("minecraft:boat","minecraft:potion","minecraft:illager_beast",
                "minecraft:zombie_pigman").contains(kind) && HistoricalFlattenedEntities.known(kind,from))) return input;
        var fields = new LinkedHashMap<>(entity.children());

        if (crosses(from, to, 1904) && kind.equals("minecraft:ocelot")) {
            int type = integer(fields.get("CatType"), 0);
            if (type == 0) {
                if (!string(fields.get("Owner"), "").isEmpty() || !string(fields.get("OwnerUUID"), "").isEmpty())
                    fields.put("Trusting", new ByteTag((byte)1));
            } else if (type > 0 && type < 4) {
                kind = "minecraft:cat";
                fields.put("id", new StringTag(kind));
                fields.put("CatType", new IntTag(type));
                fields.put("OwnerUUID", new StringTag(string(fields.get("OwnerUUID"), "")));
            }
        }
        if (crosses(from, to, 1917) && kind.equals("minecraft:cat") && integer(fields.get("CatType"), 0) == 9)
            fields.put("CatType", new IntTag(10));
        boolean villager = kind.equals("minecraft:villager");
        boolean zombie = kind.equals("minecraft:zombie_villager");
        if (crosses(from, to, 1918) && (villager || zombie)) villagerData(fields);
        if (crosses(from, to, 1955) && (villager || zombie)) rebuild(fields, villager);
        if (crosses(from, to, 1963) && villager && fields.containsKey("Gossips")) {
            var old = ChunkSidecarNbt.elements(fields.get("Gossips"));
            var kept = new ArrayList<Tag>();
            if (old != null) for (Tag entry : old) {
                if (!(entry instanceof CompoundTag gossip) || !string(gossip.children().get("Type"), "").equals("golem"))
                    kept.add(entry);
            }
            fields.put("Gossips", ChunkSidecarNbt.mixedList(kept));
        }
        if (crosses(from, to, 2505) && villager && fields.get("Brain") instanceof CompoundTag brain
                && brain.children().get("memories") instanceof CompoundTag memories) {
            var wrapped = new LinkedHashMap<String,Tag>();
            memories.children().forEach((key, value) -> wrapped.put(key, new CompoundTag(Map.of("value", value))));
            var b = new LinkedHashMap<>(brain.children());
            b.put("memories", new CompoundTag(wrapped));
            fields.put("Brain", new CompoundTag(b));
        }
        if (crosses(from,to,1928) && kind.equals("minecraft:illager_beast")) {
            kind = "minecraft:ravager";
            fields.put("id",new StringTag(kind));
        }
        if (crosses(from,to,2509) && kind.equals("minecraft:zombie_pigman")) {
            kind = "minecraft:zombified_piglin";
            fields.put("id",new StringTag(kind));
        }
        CompoundTag fixed = HistoricalEntityUuids.entity(new CompoundTag(fields), kind, from, to);
        fixed = HistoricalAttributeFix.upgrade(fixed, kind, from, to);
        fields = new LinkedHashMap<>(fixed.children());
        if (crosses(from, to, 2529) && kind.equals("minecraft:strider")) {
            Number gravity = ChunkSidecarNbt.number(fields.get("NoGravity"));
            if (gravity != null && gravity.doubleValue() != 0) fields.put("NoGravity", new ByteTag((byte)0));
        }
        if (crosses(from, to, 2535) && kind.equals("minecraft:shulker")) {
            var rotation = ChunkSidecarNbt.elements(fields.get("Rotation"));
            if (rotation != null && !rotation.isEmpty()) {
                var values = new ArrayList<Tag>();
                for (int i = 0; i < rotation.size(); i++) {
                    Number n = ChunkSidecarNbt.number(rotation.get(i));
                    double angle = n == null ? 180 : n.doubleValue();
                    values.add(new DoubleTag(i == 0 ? angle - 180 : angle));
                }
                fields.put("Rotation", ChunkSidecarNbt.mixedList(values));
            }
        }
        if (kind.equals("minecraft:spawner_minecart")) spawner(fields, from, to, depth + 1);
        if (fields.get("Passengers") instanceof ListTag passengers) {
            var entries = ChunkSidecarNbt.elements(passengers);
            // The schema reads the entire list as entities.
            boolean typed = entries.stream().allMatch(t -> t instanceof CompoundTag c
                    && c.children().get("id") instanceof StringTag s && HistoricalEntityIds.ALL.contains(id(s.value())));
            if (typed) fields.put("Passengers", ChunkSidecarNbt.mixedList(entries.stream()
                    .map(t -> entity(t, from, to, depth + 1)).toList()));
        }
        return fields.equals(entity.children()) ? entity : new CompoundTag(fields);
    }

    private static void spawner(Map<String,Tag> fields, int from, int to, int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical spawner tree exceeds depth budget");
        if (fields.get("SpawnData") instanceof CompoundTag spawn && spawn.children().get("id") instanceof StringTag)
            fields.put("SpawnData", entity(spawn, from, to, depth + 1));
        if (!(fields.get("SpawnPotentials") instanceof ListTag entries)) return;
        var values = ChunkSidecarNbt.elements(entries);
        if (!values.stream().allMatch(v -> v instanceof CompoundTag c
                && c.children().get("Entity") instanceof CompoundTag e
                && e.children().get("id") instanceof StringTag)) return;
        var fixed = new ArrayList<Tag>();
        for (Tag value : values) {
            var entry = new LinkedHashMap<>(((CompoundTag)value).children());
            entry.put("Entity", entity(entry.get("Entity"), from, to, depth + 1));
            fixed.add(new CompoundTag(entry));
        }
        fields.put("SpawnPotentials", ChunkSidecarNbt.mixedList(fixed));
    }

    private static void villagerData(Map<String,Tag> fields) {
        int profession = integer(fields.get("Profession"), 0);
        int career = integer(fields.get("Career"), 0);
        Tag level = fields.getOrDefault("CareerLevel", new IntTag(1));
        fields.remove("Profession"); fields.remove("Career"); fields.remove("CareerLevel");
        String name = switch (profession) {
            case 0 -> switch (career) { case 2 -> "fisherman"; case 3 -> "shepherd"; case 4 -> "fletcher"; default -> "farmer"; };
            case 1 -> career == 2 ? "cartographer" : "librarian";
            case 2 -> "cleric";
            case 3 -> career == 2 ? "weaponsmith" : career == 3 ? "toolsmith" : "armorer";
            case 4 -> career == 2 ? "leatherworker" : "butcher";
            case 5 -> "nitwit";
            default -> "none";
        };
        fields.put("VillagerData", new CompoundTag(Map.of("type", new StringTag("minecraft:plains"),
                "profession", new StringTag("minecraft:" + name), "level", level)));
    }

    private static void rebuild(Map<String,Tag> fields, boolean villager) {
        int fallback = villager ? 0 : 1;
        int level = fields.get("VillagerData") instanceof CompoundTag data
                ? integer(data.children().get("level"), fallback) : fallback;
        if (villager && (level == 0 || level == 1)) {
            int count = 0;
            if (fields.get("Offers") instanceof CompoundTag offers
                    && offers.children().get("Recipes") instanceof ListTag recipes
                    && ChunkSidecarNbt.elements(recipes).stream().allMatch(CompoundTag.class::isInstance))
                count = recipes.elements().size();
            level = Math.max(1, Math.min(5, count / 2));
            if (level > 1 && fields.get("VillagerData") instanceof CompoundTag data) {
                var d = new LinkedHashMap<>(data.children());
                d.put("level", new IntTag(level)); fields.put("VillagerData", new CompoundTag(d));
            }
        }
        if (ChunkSidecarNbt.number(fields.get("Xp")) == null) {
            int xp = switch (level) { case 2 -> 10; case 3 -> 50; case 4 -> 100; default -> level >= 5 ? 150 : 0; };
            fields.put("Xp", new IntTag(xp));
        }
    }

    /** Player-owned fields only. Embedded entities and item tags are separate inputs. */
    public static CompoundTag player(CompoundTag input, int from, int to) {
        range(from, to);
        var fixed = HistoricalEntityUuids.player(input, from, to);
        fixed = HistoricalAttributeFix.upgrade(fixed, null, from, to);
        if (!crosses(from, to, 2537) || ChunkSidecarNbt.number(fixed.children().get("Dimension")) == null)
            return fixed;
        var fields = new LinkedHashMap<>(fixed.children());
        int dimension = integer(fields.get("Dimension"), 0);
        fields.put("Dimension", new StringTag(dimension == -1 ? "minecraft:the_nether"
                : dimension == 1 ? "minecraft:the_end" : "minecraft:overworld"));
        return new CompoundTag(fields);
    }

    /** Selected block-entity fields. The caller identifies the schema's block-entity type. */
    public static CompoundTag block(CompoundTag input, String blockId, int from, int to) {
        range(from, to);
        String kind = id(blockId);
        var fields = new LinkedHashMap<>(input.children());
        if (crosses(from, to, 1914) && kind.equals("minecraft:chest")
                && string(fields.get("LootTable"), "").equals("minecraft:chests/village_blacksmith"))
            fields.put("LootTable", new StringTag("minecraft:chests/village/village_weaponsmith"));
        if (crosses(from,to,1953) && kind.equals("minecraft:banner")
                && fields.get("CustomName") instanceof StringTag title) {
            String renamed = title.value().replace("\"translate\":\"block.minecraft.illager_banner\"",
                    "\"translate\":\"block.minecraft.ominous_banner\"");
            if (!renamed.equals(title.value())) fields.put("CustomName",new StringTag(renamed));
        }
        if (crosses(from, to, 2501) && List.of("minecraft:furnace","minecraft:blast_furnace","minecraft:smoker").contains(kind)) {
            int size = integer(fields.remove("RecipesUsedSize"), 0);
            // Visit only present canonical recipe indices, in native numeric order.
            var indices = new TreeSet<Integer>();
            for (String key : fields.keySet()) {
                String prefix = key.startsWith("RecipeLocation") ? "RecipeLocation"
                        : key.startsWith("RecipeAmount") ? "RecipeAmount" : null;
                if (prefix == null || size <= 0) continue;
                try {
                    int index = Integer.parseInt(key.substring(prefix.length()));
                    if (index >= 0 && index < size && key.equals(prefix + index)) indices.add(index);
                } catch (NumberFormatException ignored) { }
            }
            var used = new LinkedHashMap<String,Tag>();
            for (int i : indices) {
                int amount = integer(fields.remove("RecipeAmount" + i), 0);
                String recipe = string(fields.remove("RecipeLocation" + i), "");
                if (amount > 0 && !recipe.isEmpty()) used.put(id(recipe), new IntTag(amount));
            }
            fields.put("RecipesUsed", new CompoundTag(used));
        }
        var fixed = HistoricalEntityUuids.block(new CompoundTag(fields), kind, from, to);
        fields = new LinkedHashMap<>(fixed.children());
        if (kind.equals("minecraft:mob_spawner")) spawner(fields, from, to, 0);
        if (crosses(from, to, 2518) && kind.equals("minecraft:jigsaw")) {
            String name = string(fields.remove("attachement_type"), "minecraft:empty");
            String pool = string(fields.remove("target_pool"), "minecraft:empty");
            fields.put("name", new StringTag(name)); fields.put("target", new StringTag(name));
            fields.put("pool", new StringTag(pool));
        }
        return new CompoundTag(fields);
    }

    /** The legacy item tag, before its conversion to components. */
    public static CompoundTag itemTag(CompoundTag input, String itemId, int from, int to) {
        range(from, to);
        var fixed = HistoricalEntityUuids.itemTag(input, id(itemId), from, to);
        if (!crosses(from, to, 2523) || !(fixed.children().get("AttributeModifiers") instanceof ListTag list))
            return fixed;
        var values = new ArrayList<Tag>();
        for (Tag raw : ChunkSidecarNbt.elements(list)) {
            if (raw instanceof CompoundTag modifier && modifier.children().get("AttributeName") instanceof StringTag name) {
                var m = new LinkedHashMap<>(modifier.children());
                m.put("AttributeName", new StringTag(HistoricalAttributeNames.LEGACY.getOrDefault(name.value(), name.value())));
                values.add(new CompoundTag(m));
            } else values.add(raw);
        }
        var fields = new LinkedHashMap<>(fixed.children());
        fields.put("AttributeModifiers", ChunkSidecarNbt.mixedList(values));
        return new CompoundTag(fields);
    }
}
