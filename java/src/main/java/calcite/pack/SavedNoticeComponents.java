package calcite.pack;

// Port of Calcite registry/components.calx for item templates in passive dialogs.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import static calcite.pack.OrdinaryRegistryCodec.*;
import static calcite.pack.SavedNoticeDecorations.*;
import static calcite.pack.SavedNoticeItems.*;

import calcite.data.JsonReader.NumberToken;
import calcite.pack.SavedDimensions.Bindings;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.CommandSnbtPrefix;

import java.util.*;
import java.util.function.Function;

final class SavedNoticeComponents {
    private SavedNoticeComponents() {}

    private static final ListTag NONE = new ListTag(0, List.of());
    private static final ByteTag NO = new ByteTag((byte) 0), YES = new ByteTag((byte) 1);
    private static final Set<String> COLORS =
            Set.of(
                    "white",
                    "orange",
                    "magenta",
                    "light_blue",
                    "yellow",
                    "lime",
                    "pink",
                    "gray",
                    "light_gray",
                    "cyan",
                    "purple",
                    "blue",
                    "brown",
                    "green",
                    "red",
                    "black");
    private static final Map<String, Set<String>> ENUMS =
            Map.ofEntries(
                    Map.entry("fox/variant", Set.of("red", "snow")),
                    Map.entry("salmon/size", Set.of("small", "medium", "large")),
                    Map.entry(
                            "parrot/variant",
                            Set.of("red_blue", "blue", "green", "yellow_blue", "gray")),
                    Map.entry(
                            "tropical_fish/pattern",
                            Set.of(
                                    "kob",
                                    "sunstreak",
                                    "snooper",
                                    "dasher",
                                    "brinely",
                                    "spotty",
                                    "flopper",
                                    "stripey",
                                    "glitter",
                                    "blockfish",
                                    "betty",
                                    "clayfish")),
                    Map.entry("mooshroom/variant", Set.of("red", "brown")),
                    Map.entry(
                            "rabbit/variant",
                            Set.of(
                                    "brown",
                                    "white",
                                    "black",
                                    "white_splotched",
                                    "gold",
                                    "salt",
                                    "evil")),
                    Map.entry(
                            "horse/variant",
                            Set.of(
                                    "white",
                                    "creamy",
                                    "chestnut",
                                    "brown",
                                    "black",
                                    "gray",
                                    "dark_brown")),
                    Map.entry("llama/variant", Set.of("creamy", "white", "brown", "gray")),
                    Map.entry("axolotl/variant", Set.of("lucy", "wild", "gold", "cyan", "blue")));
    private static final Set<String> VARIANTS =
            Set.of(
                    "wolf/variant",
                    "wolf/sound_variant",
                    "pig/variant",
                    "pig/sound_variant",
                    "cow/variant",
                    "cow/sound_variant",
                    "chicken/variant",
                    "chicken/sound_variant",
                    "zombie_nautilus/variant",
                    "frog/variant",
                    "cat/variant",
                    "cat/sound_variant",
                    "painting/variant");

    private static Tag id(Object v) {
        return new StringTag(identifier(string(v)));
    }

    private static Tag text(Object v) {
        return new StringTag(string(v));
    }

    private static IntTag integer(Object v) {
        return new IntTag(number(v).intValue());
    }

    private static IntTag nonnegativeInt(Object v) {
        return SavedDimensions.boundedInt(v, 0, Integer.MAX_VALUE, "Value must be non-negative: ");
    }

    private static IntTag positiveInt(Object v) {
        return SavedDimensions.boundedInt(v, 1, Integer.MAX_VALUE, "Value must be positive: ");
    }

    private static FloatTag floating(Object v) {
        return new FloatTag(SavedDimensions.finiteFloat(v));
    }

    private static FloatTag positive(Object v) {
        var n = floating(v);
        if (n.value() <= 0) throw invalid("Value must be positive: " + n.value());
        return n;
    }

    private static FloatTag nonnegative(Object v) {
        var n = floating(v);
        if (n.value() < 0) throw invalid("Value must be non-negative: " + n.value());
        return n;
    }

    private static Tag fixed(String group, Object v, Bindings b) {
        if (PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.contains("minecraft:" + group))
            return SavedDimensions.holder(group, v, b, false);
        return new StringTag(known(group, v));
    }

    private static Tag holders(String group, Object v, Bindings b) {
        if (PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.contains("minecraft:" + group)
                || group.equals("block")) return SavedDimensions.holders(group, v, b);
        if (v instanceof String raw && raw.startsWith("#"))
            throw outside("unsupported static " + group + " tag");
        if (v instanceof List<?> rows) {
            var names = rows.stream().map(x -> fixed(group, x, b)).toList();
            return names.size() == 1
                    ? names.getFirst()
                    : new ListTag(names.isEmpty() ? 0 : 8, names);
        }
        return fixed(group, v, b);
    }

    static Tag read(String key, Object v, Bindings b, int depth) {
        if (ENUMS.containsKey(key)) return choice(v, ENUMS.get(key));
        if (VARIANTS.contains(key)) return fixed(key.replace('/', '_'), v, b);
        Function<Object, Tag> nested = x -> stack(x, b, depth + 1);
        return switch (key) {
            case "wolf/collar",
                    "cat/collar",
                    "sheep/color",
                    "shulker/color",
                    "cushion/color",
                    "tropical_fish/base_color",
                    "tropical_fish/pattern_color" ->
                    choice(v, COLORS);
            case "damage_type", "block_transformer" -> fixed(key, v, b);
            case "villager/variant" -> fixed("villager_type", v, b);
            case "jukebox_playable" -> fixed("jukebox_song", v, b);
            case "provides_pottery_pattern" -> fixed("decorated_pot_pattern", v, b);
            case "provides_banner_patterns" -> holders("banner_pattern", v, b);
            case "use_remainder", "sulfur_cube_content" -> nested.apply(v);
            case "charged_projectiles", "bundle_contents" -> {
                if (key.equals("charged_projectiles")
                        && v instanceof List<?> list
                        && list.size() > 1024) throw outside("charged projectile limit");
                yield listOf(v, 10, nested);
            }
            case "map_id" -> integer(v);
            case "potion_duration_scale" -> nonnegative(v);
            case "ominous_bottle_amplifier" ->
                    SavedDimensions.boundedInt(v, 0, 4, "Value must be within range [0;4]: ");
            case "recipes" -> listOf(v, 8, SavedNoticeComponents::id);
            case "break_sound" -> OrdinaryRegistryCodec.sound(v);
            case "custom_data", "bucket_entity_data" -> custom(v);
            case "block_entity_data" -> typedData("block_entity_type", v);
            case "food" -> {
                var r = new Row(v);
                r.required("nutrition", SavedNoticeComponents::nonnegativeInt);
                r.required("saturation", SavedNoticeComponents::floating);
                r.optional("can_always_eat", SavedDimensions::flag, NO);
                yield r.result();
            }
            case "use_cooldown" -> {
                var r = new Row(v);
                r.required("seconds", SavedNoticeComponents::positive);
                r.optional("cooldown_group", SavedNoticeComponents::id, null);
                yield r.result();
            }
            case "damage_resistant" -> {
                var r = new Row(v);
                r.required("types", x -> holders("damage_type", x, b));
                yield r.result();
            }
            case "weapon" -> {
                var r = new Row(v);
                r.optional(
                        "item_damage_per_attack",
                        SavedNoticeComponents::nonnegativeInt,
                        new IntTag(1));
                r.optional(
                        "disable_blocking_for_seconds",
                        SavedNoticeComponents::nonnegative,
                        new FloatTag(0));
                yield r.result();
            }
            case "enchantable", "villager_food" -> {
                var r = new Row(v);
                r.required(
                        key.equals("enchantable") ? "value" : "nutrition",
                        SavedNoticeComponents::positiveInt);
                yield r.result();
            }
            case "repairable" -> {
                var r = new Row(v);
                r.required("items", x -> holders("item", x, b));
                yield r.result();
            }
            case "piercing_weapon" -> {
                var r = new Row(v);
                r.optional("deals_knockback", SavedDimensions::flag, YES);
                r.optional("dismounts", SavedDimensions::flag, NO);
                r.optional("sound", OrdinaryRegistryCodec::sound, null);
                r.optional("hit_sound", OrdinaryRegistryCodec::sound, null);
                yield r.result();
            }
            case "pot_decorations" -> {
                var r = new Row(v);
                for (String face : List.of("back", "left", "right", "front"))
                    r.optional(face, nested, null);
                yield r.result();
            }
            case "block_state" -> {
                var out = new HashMap<String, Tag>();
                map(v).forEach((k, x) -> out.put((String) k, text(x)));
                yield new CompoundTag(out);
            }
            case "container_loot" -> {
                var r = new Row(v);
                r.required("loot_table", SavedNoticeComponents::id);
                r.optional("seed", x -> new LongTag(number(x).longValue()), new LongTag(0));
                yield r.result();
            }
            case "mob_visibility" -> {
                var r = new Row(v);
                r.required("targeting_entity_types", x -> holders("entity_type", x, b));
                r.required("visibility", x -> bounded(x, 0, 10));
                yield r.result();
            }
            case "custom_model_data" -> {
                var r = new Row(v);
                r.optional("floats", x -> listOf(x, 5, SavedNoticeComponents::floating), NONE);
                r.optional("flags", x -> listOf(x, 1, SavedDimensions::flag), NONE);
                r.optional("strings", x -> listOf(x, 8, SavedNoticeComponents::text), NONE);
                r.optional("colors", x -> listOf(x, 3, SavedNoticeItems::rgb), NONE);
                yield r.result();
            }
            case "attack_animation", "interact_animation" -> {
                var r = new Row(v);
                r.optional(
                        "type",
                        x -> choice(x, Set.of("none", "whack", "stab")),
                        new StringTag("whack"));
                r.optional("duration", SavedNoticeComponents::nonnegativeInt, new IntTag(6));
                yield r.result();
            }
            case "death_protection" -> {
                var r = new Row(v);
                r.optional("death_effects", x -> listOf(x, 10, y -> consumeEffect(y, b)), NONE);
                yield r.result();
            }
            case "suspicious_stew_effects" ->
                    listOf(
                            v,
                            10,
                            x -> {
                                var r = new Row(x);
                                r.required("id", y -> fixed("mob_effect", y, b));
                                if (r.fields.get("duration") instanceof NumberToken)
                                    r.optional(
                                            "duration",
                                            SavedNoticeComponents::integer,
                                            new IntTag(160));
                                return r.result();
                            });
            case "blocks_attacks" -> blocksAttacks(v, b);
            case "kinetic_weapon" -> kinetic(v);
            case "trim" -> {
                var r = new Row(v);
                r.required("material", x -> inline("trim_material", x, b));
                r.required("pattern", x -> inline("trim_pattern", x, b));
                yield r.result();
            }
            case "instrument", "provides_trim_material" ->
                    inline(key.equals("instrument") ? key : "trim_material", v, b);
            case "lodestone_tracker" -> {
                var r = new Row(v);
                r.optional(
                        "target",
                        x -> {
                            var t = new Row(x);
                            t.required("dimension", SavedNoticeComponents::id);
                            t.required("pos", SavedNoticeComponents::vec3i);
                            return t.result();
                        },
                        null);
                r.optional("tracked", SavedDimensions::flag, YES);
                yield r.result();
            }
            case "fireworks" -> {
                var r = new Row(v);
                r.optional("flight_duration", x -> new ByteTag(number(x).byteValue()), NO);
                r.optional(
                        "explosions",
                        x -> {
                            if (x instanceof List<?> l && l.size() > 256)
                                throw outside("firework explosion limit");
                            return listOf(x, 10, SavedNoticeDecorations::firework);
                        },
                        NONE);
                yield r.result();
            }
            case "banner_patterns" ->
                    listOf(
                            v,
                            10,
                            x -> {
                                var r = new Row(x);
                                r.required("pattern", y -> inline("banner_pattern", y, b));
                                r.required("color", y -> choice(y, COLORS));
                                return r.result();
                            });
            case "bees" ->
                    listOf(
                            v,
                            10,
                            x -> {
                                var r = new Row(x);
                                r.required("entity_data", y -> typedData("entity_type", y));
                                r.required("ticks_in_hive", SavedNoticeComponents::integer);
                                r.required("min_ticks_in_hive", SavedNoticeComponents::integer);
                                return r.result();
                            });
            case "compostable", "cooking_fuel", "brewing_fuel" -> {
                var r = new Row(v);
                r.required(
                        switch (key) {
                            case "compostable" -> "layers";
                            case "cooking_fuel" -> "burn_time";
                            default -> "uses";
                        },
                        x -> x instanceof NumberToken ? integer(x) : id(x));
                if (!key.equals("compostable"))
                    r.required(
                            "speed_multiplier",
                            x -> x instanceof NumberToken ? floating(x) : id(x));
                yield r.result();
            }
            default -> throw outside("unsupported passive component minecraft:" + key);
        };
    }

    private static Tag bounded(Object v, float min, float max) {
        var n = floating(v);
        if (n.value() < min || n.value() > max)
            throw invalid("Value must be within range [" + min + ";" + max + "]: " + n.value());
        return n;
    }

    private static Tag vec3i(Object v) {
        if (!(v instanceof List<?> l) || l.size() != 3)
            throw invalid("Input is not a list of 3 ints");
        return new IntArrayTag(l.stream().mapToInt(x -> number(x).intValue()).toArray());
    }

    static Tag tool(Object v, Bindings b) {
        var r = new Row(v);
        r.required(
                "rules",
                x ->
                        listOf(
                                x,
                                10,
                                y -> {
                                    var rule = new Row(y);
                                    rule.required("blocks", z -> holders("block", z, b));
                                    rule.optional("speed", SavedNoticeComponents::positive, null);
                                    rule.optional("correct_for_drops", SavedDimensions::flag, null);
                                    return rule.result();
                                }));
        r.optional("default_mining_speed", SavedNoticeComponents::floating, new FloatTag(1));
        r.optional("damage_per_block", SavedNoticeComponents::nonnegativeInt, new IntTag(1));
        r.optional("can_destroy_blocks_in_creative", SavedDimensions::flag, YES);
        return r.result();
    }

    static Tag consumeEffect(Object v, Bindings b) {
        var r = new Row(v);
        String type = known("consume_effect_type", required(r.fields, "type"));
        switch (type) {
            case "minecraft:apply_effects" -> {
                r.required("effects", x -> listOf(x, 10, y -> effect(y, true, 0, true)));
                r.optional(
                        "probability",
                        x -> {
                            var n = floating(x);
                            if (n.value() < 0 || n.value() > 1)
                                throw invalid("Value " + n.value() + " outside of range [0.0:1.0]");
                            return n;
                        },
                        new FloatTag(1));
            }
            case "minecraft:remove_effects" ->
                    r.required("effects", x -> holders("mob_effect", x, b));
            case "minecraft:clear_all_effects" -> {}
            case "minecraft:teleport_randomly" -> {
                r.optional("diameter", SavedNoticeComponents::positive, new FloatTag(16));
                r.optional("directional_particles", SavedDimensions::flag, YES);
            }
            case "minecraft:play_sound" -> r.required("sound", OrdinaryRegistryCodec::sound);
            default -> throw outside("unsupported consume effect type " + type);
        }
        r.out.put("type", new StringTag(type));
        return r.result();
    }

    private static Tag inline(String group, Object v, Bindings b) {
        if (v instanceof String) return fixed(group, v, b);
        var r = new Row(v);
        switch (group) {
            case "banner_pattern" -> {
                r.required("asset_id", SavedNoticeComponents::id);
                r.required("translation_key", SavedNoticeComponents::text);
            }
            case "trim_pattern" -> {
                r.required("asset_id", SavedNoticeComponents::id);
                r.required("description", OrdinaryRegistryCodec::savedLabel);
                r.optional("decal", SavedDimensions::flag, null);
                r.out.putIfAbsent("decal", NO);
            }
            case "trim_material" -> {
                r.required("palette_id", SavedNoticeComponents::id);
                r.required("description", OrdinaryRegistryCodec::savedLabel);
            }
            case "instrument" -> {
                r.required("sound_event", OrdinaryRegistryCodec::sound);
                r.required("use_duration", SavedNoticeComponents::nonnegative);
                r.required("range", SavedNoticeComponents::positive);
                r.optional(
                        "durability_damage", SavedNoticeComponents::nonnegativeInt, new IntTag(0));
                r.required("description", OrdinaryRegistryCodec::savedLabel);
            }
            default -> throw outside("inline holder " + group);
        }
        return r.result();
    }

    private static Tag blocksAttacks(Object v, Bindings b) {
        var r = new Row(v);
        r.optional("block_delay_seconds", SavedNoticeComponents::nonnegative, new FloatTag(0));
        r.optional("disable_cooldown_scale", SavedNoticeComponents::nonnegative, new FloatTag(1));
        var defaultReduction =
                new CompoundTag(Map.of("base", new FloatTag(0), "factor", new FloatTag(1)));
        r.optional(
                "damage_reductions",
                x ->
                        listOf(
                                x,
                                10,
                                y -> {
                                    var t = new Row(y);
                                    t.optional(
                                            "horizontal_blocking_angle",
                                            SavedNoticeComponents::positive,
                                            new FloatTag(90));
                                    t.optional("type", z -> holders("damage_type", z, b), null);
                                    t.required("base", SavedNoticeComponents::floating);
                                    t.required("factor", SavedNoticeComponents::floating);
                                    return t.result();
                                }),
                new ListTag(10, List.of(defaultReduction)));
        r.optional(
                "item_damage",
                x -> {
                    var t = new Row(x);
                    t.required("threshold", SavedNoticeComponents::nonnegative);
                    t.required("base", SavedNoticeComponents::floating);
                    t.required("factor", SavedNoticeComponents::floating);
                    return t.result();
                },
                new CompoundTag(
                        Map.of(
                                "threshold",
                                new FloatTag(1),
                                "base",
                                new FloatTag(0),
                                "factor",
                                new FloatTag(1))));
        r.optional("bypassed_by", x -> holders("damage_type", x, b), null);
        r.optional("block_sound", OrdinaryRegistryCodec::sound, null);
        r.optional("disabled_sound", OrdinaryRegistryCodec::sound, null);
        return r.result();
    }

    private static Tag kinetic(Object v) {
        var r = new Row(v);
        r.optional("contact_cooldown_ticks", SavedNoticeComponents::nonnegativeInt, new IntTag(10));
        r.optional("delay_ticks", SavedNoticeComponents::nonnegativeInt, new IntTag(0));
        for (String field :
                List.of("dismount_conditions", "knockback_conditions", "damage_conditions"))
            r.optional(
                    field,
                    x -> {
                        var t = new Row(x);
                        t.required("max_duration_ticks", SavedNoticeComponents::nonnegativeInt);
                        t.optional("min_speed", SavedNoticeComponents::floating, new FloatTag(0));
                        t.optional(
                                "min_relative_speed",
                                SavedNoticeComponents::floating,
                                new FloatTag(0));
                        return t.result();
                    },
                    null);
        r.optional("forward_movement", SavedNoticeComponents::floating, new FloatTag(0));
        r.optional("damage_multiplier", SavedNoticeComponents::floating, new FloatTag(1));
        r.optional("sound", OrdinaryRegistryCodec::sound, null);
        r.optional("hit_sound", OrdinaryRegistryCodec::sound, null);
        return r.result();
    }

    private static CompoundTag custom(Object v) {
        if (v instanceof Map<?, ?> m) {
            var out = new HashMap<String, Tag>();
            m.forEach((k, x) -> out.put((String) k, jsonTag(x)));
            return new CompoundTag(out);
        }
        if (v instanceof String s) {
            var parsed = CommandSnbtPrefix.read(s, 0);
            if (parsed.isPresent()
                    && parsed.get().value() instanceof CompoundTag c
                    && s.substring(parsed.get().end()).isBlank()) return c;
        }
        throw outside("unsupported custom item data representation");
    }

    private static Tag jsonTag(Object v) {
        if (v instanceof Map<?, ?>) return custom(v);
        if (v instanceof List<?> l) {
            var children = l.stream().map(SavedNoticeComponents::jsonTag).toList();
            return calcite.command.BlockSavedText.list(children);
        }
        return ServerWorldgenBindings.jsonTag(v);
    }

    static Tag typedData(String group, Object v) {
        var raw = custom(v);
        var old = new HashMap<>(raw.children());
        Tag rawId = old.remove("id");
        if (rawId == null) throw invalid("Expected 'id' field in " + show(v));
        if (!(rawId instanceof StringTag id)) throw outside("nonstring item entity ID");
        String kind = known(group, id.value());
        var out = new HashMap<>(old);
        out.put("id", new StringTag(kind));
        return new CompoundTag(out);
    }
}
