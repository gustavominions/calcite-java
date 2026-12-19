package calcite.world;

// Selected ItemStackComponentizationFix stages from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Selected legacy item componentization and component stages. Unsupported typed sub-tags
 * are rejected before conversion. The result is detached and has no new version stamp.
 * Nested stacks and other data types require their own stages.
 */
public final class HistoricalComponentItems {
    private HistoricalComponentItems() {}
    private static final Set<String> POTIONS = Set.of("minecraft:potion","minecraft:splash_potion",
            "minecraft:lingering_potion","minecraft:tipped_arrow");
    private static final Set<String> BUCKETS = Set.of("minecraft:pufferfish_bucket","minecraft:salmon_bucket",
            "minecraft:cod_bucket","minecraft:tropical_fish_bucket","minecraft:axolotl_bucket","minecraft:tadpole_bucket");
    private static final Set<String> CONTAINERS = Set.of("minecraft:shulker_box","minecraft:chest","minecraft:trapped_chest",
            "minecraft:furnace","minecraft:ender_chest","minecraft:dispenser","minecraft:dropper","minecraft:brewing_stand",
            "minecraft:hopper","minecraft:barrel","minecraft:smoker","minecraft:blast_furnace","minecraft:campfire",
            "minecraft:chiseled_bookshelf","minecraft:crafter");
    private static final List<String> COLORS = List.of("white","orange","magenta","light_blue","yellow","lime","pink",
            "gray","light_gray","cyan","purple","blue","brown","green","red","black");
    private static final Set<String> SIMPLE_ENTITIES = Set.of("minecraft:armor_stand","minecraft:painting","minecraft:item_frame",
            "minecraft:glow_item_frame","minecraft:bee","minecraft:pig","minecraft:cow","minecraft:sheep",
            "minecraft:chicken","minecraft:zombie","minecraft:skeleton","minecraft:creeper");
    private static final Set<String> SIMPLE_ENTITY_FIELDS = Set.of("id","Pos","Motion","Rotation","OnGround",
            "FallDistance","fall_distance","Fire","Air","Invulnerable","Silent","NoGravity","Glowing","Tags","Health",
            "AbsorptionAmount","HurtTime","DeathTime","HurtByTimestamp","NoAI","LeftHanded","PersistenceRequired",
            "CanPickUpLoot","Attributes","attributes","ArmorItems","HandItems","ArmorDropChances","HandDropChances",
            "body_armor_item","body_armor_drop_chance","saddle","equipment","drop_chances","Invisible","Small",
            "ShowArms","NoBasePlate","Marker","DisabledSlots","Pose","UUID","CustomNameVisible","Item","ItemRotation",
            "ItemDropChance","Facing","TileX","TileY","TileZ","block_pos","Passengers","Leash","leash","CustomName","Age","InLove",
            "LoveCause","IsBaby","Powered","ExplosionRadius","Fuse","ignited","CanBreakDoors","ConversionTime",
            "AngerTime","HasNectar","HasStung","HivePos","FlowerPos","hive_pos","flower_pos","TicksSincePollination",
            "CannotEnterHiveTicks","CropsGrownSincePollination","locator_bar_icon","Fixed","ItemInvisible","Saddle",
            "SaddleItem","SleepingX","SleepingY","SleepingZ","sleeping_pos","variant","facing");
    private static final Set<String> BOOLEAN_PROPERTIES = Set.of("attached","bottom","conditional","disarmed",
            "drag","enabled","extended","eye","falling","hanging","has_bottle_0","has_bottle_1","has_bottle_2",
            "has_record","has_book","inverted","in_wall","lit","locked","occupied","open","persistent","powered",
            "short","signal_fire","snowy","triggered","unstable","waterlogged","berries","bloom","shrieking",
            "can_summon","up","down","north","east","south","west","slot_0_occupied","slot_1_occupied",
            "slot_2_occupied","slot_3_occupied","slot_4_occupied","slot_5_occupied","cracked","crafting");
    private static String string(Tag raw) { return raw instanceof StringTag s ? s.value() : ""; }
    private static String qualified(String s) {
        return s.startsWith(":") ? "minecraft" + s : s.indexOf(':') < 0 ? "minecraft:" + s : s;
    }
    private static int integer(Tag raw,int fallback) {
        Number n = ChunkSidecarNbt.number(raw); return n == null ? fallback : n.intValue();
    }
    private static void move(Map<String,Tag> source,String key,Map<String,Tag> dest,String target) {
        Tag v = source.remove(key); if (v != null) dest.put(target,v);
    }
    private static boolean validJson(Tag raw) {
        if (!(raw instanceof StringTag s)) return false;
        try { JsonReader.parseTree(s.value()); return true; }
        catch (IllegalArgumentException invalid) { return false; }
    }
    private static String quote(String text) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b"); case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n"); case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t");
                default -> { if (c < 32) out.append(String.format("\\u%04x",(int)c)); else out.append(c); }
            }
        }
        return out.append('"').toString();
    }
    private static void enchantments(Map<String,Tag> tag,Map<String,Tag> components,String key,String component,boolean hide) {
        Tag raw = tag.remove(key);
        if (raw == null) return;
        var levels = new LinkedHashMap<String,Tag>();
        if (raw instanceof ListTag list) for (Tag value : ChunkSidecarNbt.elements(list)) {
            if (!(value instanceof CompoundTag e) || !(e.children().get("id") instanceof StringTag id)) continue;
            Number n = ChunkSidecarNbt.number(e.children().get("lvl"));
            if (n != null && n.intValue() > 0) levels.put(id.value(),new IntTag(Math.min(255,n.intValue())));
        }
        if (!levels.isEmpty() || hide) {
            var c = new LinkedHashMap<String,Tag>(); c.put("levels",new CompoundTag(levels));
            if (hide) c.put("show_in_tooltip",new ByteTag((byte)0));
            components.put(component,new CompoundTag(c));
        }
        if (levels.isEmpty()) components.put("minecraft:enchantment_glint_override",new ByteTag((byte)1));
    }
    private static void display(Map<String,Tag> tag,Map<String,Tag> components,String id,int hide) {
        Tag raw = tag.remove("display");
        var d = raw instanceof CompoundTag c ? new LinkedHashMap<>(c.children()) : new LinkedHashMap<String,Tag>();
        if (raw != null && !(raw instanceof CompoundTag)) tag.put("display",raw);
        Tag name = d.remove("Name");
        if (validJson(name)) components.put("minecraft:custom_name",name);
        Tag lore = d.remove("Lore");
        if (lore != null) {
            var lines = new ArrayList<Tag>();
            if (lore instanceof ListTag l) for (Tag line : ChunkSidecarNbt.elements(l)) if (validJson(line)) lines.add(line);
            components.put("minecraft:lore",ChunkSidecarNbt.mixedList(lines));
        }
        Tag color = d.remove("color");
        if (ChunkSidecarNbt.number(color) != null || (hide & 64) != 0) {
            var dyed = new LinkedHashMap<String,Tag>();
            dyed.put("rgb",new IntTag(integer(color,10511680)));
            if ((hide & 64) != 0) dyed.put("show_in_tooltip",new ByteTag((byte)0));
            components.put("minecraft:dyed_color",new CompoundTag(dyed));
        }
        Tag loc = d.remove("LocName");
        if (loc instanceof StringTag s) components.put("minecraft:item_name",new StringTag("{\"translate\":" + quote(s.value()) + "}"));
        if (id.equals("minecraft:filled_map")) { move(d,"MapColor",components,"minecraft:map_color"); }
        if (!d.isEmpty()) tag.put("display",new CompoundTag(d));
    }
    private static Tag blockState(Tag raw) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<String,Tag>();
        c.children().forEach((key,value) -> {
            Number n = ChunkSidecarNbt.number(value);
            if (n == null) m.put(key,value);
            else if (BOOLEAN_PROPERTIES.contains(key) && !(value instanceof FloatTag) && !(value instanceof DoubleTag))
                m.put(key,new StringTag(n.intValue() == 0 ? "false" : "true"));
            else m.put(key,new StringTag(n.toString()));
        });
        return new CompoundTag(m);
    }
    private static void potion(Map<String,Tag> t,Map<String,Tag> c) {
        var p = new LinkedHashMap<String,Tag>();
        Tag base = t.remove("Potion");
        if (base instanceof StringTag s && !s.value().equals("minecraft:empty")) p.put("potion",base);
        move(t,"CustomPotionColor",p,"custom_color"); move(t,"custom_potion_effects",p,"custom_effects");
        if (!p.isEmpty()) c.put("minecraft:potion_contents",new CompoundTag(p));
    }
    private static void book(Map<String,Tag> t,Map<String,Tag> c,boolean written) {
        Tag pages = t.remove("pages"), filtered = t.remove("filtered_pages");
        var out = new ArrayList<Tag>();
        if (pages instanceof ListTag l) {
            var values = ChunkSidecarNbt.elements(l);
            for (int i = 0; i < values.size(); i++) {
                var p = new LinkedHashMap<String,Tag>();
                p.put("raw",new StringTag(string(values.get(i))));
                if (filtered instanceof CompoundTag f && f.children().containsKey(Integer.toString(i)))
                    p.put("filtered",new StringTag(string(f.children().get(Integer.toString(i)))));
                out.add(new CompoundTag(p));
            }
        }
        var b = new LinkedHashMap<String,Tag>();
        if (written) {
            var title = new LinkedHashMap<String,Tag>();
            title.put("raw",new StringTag(string(t.remove("title"))));
            Tag f = t.remove("filtered_title"); if (f instanceof StringTag) title.put("filtered",f);
            b.put("title",new CompoundTag(title));
            move(t,"author",b,"author"); move(t,"resolved",b,"resolved"); move(t,"generation",b,"generation");
        }
        if (!out.isEmpty()) b.put("pages",ChunkSidecarNbt.mixedList(out));
        if (written || !out.isEmpty()) c.put(written ? "minecraft:written_book_content" : "minecraft:writable_book_content",new CompoundTag(b));
    }
    /** Move the supported block-entity subfields, retaining its remaining data when present. */
    private static void blockEntity(Map<String,Tag> tag,Map<String,Tag> components) {
        if (!(tag.get("BlockEntityTag") instanceof CompoundTag block)) {
            move(tag,"BlockEntityTag",components,"minecraft:block_entity_data");
            return;
        }
        tag.remove("BlockEntityTag");
        var be = new LinkedHashMap<>(block.children());
        String id = qualified(string(be.get("id")));
        move(be,"Lock",components,"minecraft:lock");
        if (be.containsKey("LootTable")) {
            var loot = new LinkedHashMap<String,Tag>();
            move(be,"LootTable",loot,"loot_table");
            Number seed = ChunkSidecarNbt.number(be.remove("LootTableSeed"));
            if (seed != null && seed.longValue() != 0) loot.put("seed",new LongTag(seed.longValue()));
            components.put("minecraft:container_loot",new CompoundTag(loot));
        }
        if (id.equals("minecraft:skull")) move(be,"note_block_sound",components,"minecraft:note_block_sound");
        else if (id.equals("minecraft:banner")) {
            move(be,"patterns",components,"minecraft:banner_patterns");
            Number base = ChunkSidecarNbt.number(be.remove("Base"));
            if (base != null) {
                int n = base.intValue();
                components.put("minecraft:base_color",new StringTag(COLORS.get(n >= 0 && n < COLORS.size() ? n : 0)));
            }
        } else if (id.equals("minecraft:beehive")) move(be,"bees",components,"minecraft:bees");
        else if (CONTAINERS.contains(id) && be.remove("Items") instanceof ListTag items) {
            var slots = new ArrayList<Tag>();
            for (Tag item : ChunkSidecarNbt.elements(items)) {
                int slot = 0;
                if (item instanceof CompoundTag stack) {
                    var fields = new LinkedHashMap<>(stack.children());
                    slot = integer(fields.remove("Slot"),0) & 255;
                    item = new CompoundTag(fields);
                }
                slots.add(new CompoundTag(Map.of("slot",new IntTag(slot),"item",item)));
            }
            if (!slots.isEmpty()) components.put("minecraft:container",ChunkSidecarNbt.mixedList(slots));
        }
        var withoutId = new LinkedHashMap<>(be); withoutId.remove("id");
        if (!withoutId.isEmpty()) components.put("minecraft:block_entity_data",new CompoundTag(be));
    }
    private static CompoundTag componentize(CompoundTag input) {
        if (!(input.children().get("id") instanceof StringTag id) || ChunkSidecarNbt.number(input.children().get("Count")) == null)
            return input;
        String kind = qualified(id.value());
        var root = new LinkedHashMap<>(input.children());
        Tag raw = root.remove("tag");
        var t = raw instanceof CompoundTag c ? new LinkedHashMap<>(c.children()) : new LinkedHashMap<String,Tag>();
        int hide = integer(t.remove("HideFlags"),0);
        var c = new LinkedHashMap<String,Tag>();
        Tag damage = t.remove("Damage"), repair = t.remove("RepairCost");
        if (damage != null && !damage.equals(new IntTag(0))) c.put("minecraft:damage",damage);
        if (repair != null && !repair.equals(new IntTag(0))) c.put("minecraft:repair_cost",repair);
        move(t,"CustomModelData",c,"minecraft:custom_model_data");
        if (t.containsKey("BlockStateTag")) c.put("minecraft:block_state",blockState(t.remove("BlockStateTag")));
        move(t,"EntityTag",c,"minecraft:entity_data");
        if (t.containsKey("BlockEntityTag")) blockEntity(t,c);
        if (integer(t.remove("Unbreakable"),0) != 0) {
            var u = new LinkedHashMap<String,Tag>();
            if ((hide & 4) != 0) u.put("show_in_tooltip",new ByteTag((byte)0));
            c.put("minecraft:unbreakable",new CompoundTag(u));
        }
        enchantments(t,c,"Enchantments","minecraft:enchantments",(hide & 1) != 0);
        if (kind.equals("minecraft:enchanted_book"))
            enchantments(t,c,"StoredEnchantments","minecraft:stored_enchantments",(hide & 32) != 0);
        display(t,c,kind,hide);
        HistoricalItemPredicates.componentize(t,c,"CanDestroy","minecraft:can_break",(hide & 8) != 0);
        HistoricalItemPredicates.componentize(t,c,"CanPlaceOn","minecraft:can_place_on",(hide & 16) != 0);
        if (t.containsKey("AttributeModifiers")) {
            Tag mods = t.remove("AttributeModifiers");
            c.putAll(HistoricalItemAttributes.legacy(mods,3818,(hide & 2) != 0,3819));
        }
        if (t.containsKey("Trim")) {
            Tag trim = t.remove("Trim");
            if ((hide & 128) != 0 && trim instanceof CompoundTag tr) {
                var m = new LinkedHashMap<>(tr.children()); m.put("show_in_tooltip",new ByteTag((byte)0)); trim = new CompoundTag(m);
            }
            c.put("minecraft:trim",trim);
        }
        if ((hide & 32) != 0) c.put("minecraft:hide_additional_tooltip",new CompoundTag(Map.of()));
        if (kind.equals("minecraft:crossbow")) {
            t.remove("Charged"); Tag shots = t.remove("ChargedProjectiles");
            if (shots != null && (!(shots instanceof ListTag l) || !l.elements().isEmpty()))
                c.put("minecraft:charged_projectiles",shots);
        }
        if (kind.equals("minecraft:bundle")) {
            Tag items = t.remove("Items");
            if (items != null && (!(items instanceof ListTag l) || !l.elements().isEmpty())) c.put("minecraft:bundle_contents",items);
        }
        if (kind.equals("minecraft:filled_map")) {
            move(t,"map",c,"minecraft:map_id"); HistoricalItemMaps.componentize(t,c);
        }
        HistoricalItemFireworks.componentize(t,c,kind);
        if (POTIONS.contains(kind)) potion(t,c);
        if (kind.equals("minecraft:writable_book") || kind.equals("minecraft:written_book")) book(t,c,kind.equals("minecraft:written_book"));
        if (kind.equals("minecraft:suspicious_stew")) move(t,"effects",c,"minecraft:suspicious_stew_effects");
        if (kind.equals("minecraft:debug_stick")) move(t,"DebugProperty",c,"minecraft:debug_stick_state");
        if (BUCKETS.contains(kind)) {
            var bucket = new LinkedHashMap<String,Tag>();
            for (String key : List.of("NoAI","Silent","NoGravity","Glowing","Invulnerable","Health","Age","Variant","HuntingCooldown","BucketVariantTag"))
                move(t,key,bucket,key);
            if (!bucket.isEmpty()) c.put("minecraft:bucket_entity_data",new CompoundTag(bucket));
        }
        if (kind.equals("minecraft:goat_horn")) move(t,"instrument",c,"minecraft:instrument");
        if (kind.equals("minecraft:knowledge_book")) move(t,"Recipes",c,"minecraft:recipes");
        if (kind.equals("minecraft:compass")) {
            Tag pos = t.remove("LodestonePos"), dim = t.remove("LodestoneDimension");
            if (pos != null || dim != null) {
                var tracker = new LinkedHashMap<String,Tag>();
                if (pos != null && dim != null) tracker.put("target",new CompoundTag(Map.of("pos",pos,"dimension",dim)));
                if (t.containsKey("LodestoneTracked") && integer(t.remove("LodestoneTracked"),1) == 0)
                    tracker.put("tracked",new ByteTag((byte)0));
                c.put("minecraft:lodestone_tracker",new CompoundTag(tracker));
            }
        }
        if (kind.equals("minecraft:player_head") && t.containsKey("SkullOwner"))
            c.put("minecraft:profile",HistoricalBlockFormatFix.profile(t.remove("SkullOwner")));
        if (raw != null && !(raw instanceof CompoundTag)) c.put("minecraft:custom_data",raw);
        else if (!t.isEmpty()) c.put("minecraft:custom_data",new CompoundTag(t));
        root.remove("id"); Tag count = root.remove("Count");
        root.put("id",new StringTag(kind)); root.put("count",new IntTag(ChunkSidecarNbt.number(count).intValue()));
        if (!c.isEmpty()) root.put("components",new CompoundTag(c));
        return new CompoundTag(root);
    }

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }
    private static Tag mapStack(Tag raw,int from,int to,int depth) {
        if (!(raw instanceof CompoundTag stack)) return raw;
        return selected(stack,from,to,depth + 1);
    }
    private static Tag stackList(Tag raw,int from,int to,int depth) {
        if (!(raw instanceof ListTag list)) return raw;
        var out = new ArrayList<Tag>();
        for (Tag value : ChunkSidecarNbt.elements(list)) out.add(mapStack(value,from,to,depth));
        return ChunkSidecarNbt.mixedList(out);
    }
    private static String itemBlockId(String item) {
        if (!item.startsWith("minecraft:")) return "";
        String path = item.substring(10);
        if (path.equals("trapped_chest")) return "minecraft:chest";
        if (path.equals("shield") || path.endsWith("_banner")) return "minecraft:banner";
        if (path.endsWith("_shulker_box")) return "minecraft:shulker_box";
        if (path.endsWith("_head") || path.endsWith("_skull")) return "minecraft:skull";
        if (path.equals("bee_nest")) return "minecraft:beehive";
        return CONTAINERS.contains(item) || item.equals("minecraft:beehive") ? item : "";
    }
    private static String itemEntityId(String item) {
        if (!item.startsWith("minecraft:")) return "";
        String path = item.substring(10);
        if (path.equals("armor_stand") || path.equals("painting") || path.equals("item_frame")) return item;
        if (path.endsWith("_spawn_egg")) {
            String id = "minecraft:" + path.substring(0,path.length() - "_spawn_egg".length());
            if (HistoricalEntityIds.ALL.contains(id)) return id;
        }
        return "";
    }
    private static void prepareEntityItems(Map<String,Tag> e,int from,int target,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        String id = qualified(string(e.get("id")));
        if (!SIMPLE_ENTITIES.contains(id))
            throw new UnsupportedOperationException("unsupported nested legacy item entity " + id);
        if (crosses(from,target,3090) && id.equals("minecraft:painting")) {
            move(e,"Motive",e,"variant"); move(e,"Facing",e,"facing");
        }
        for (String key : List.of("HandItems","ArmorItems"))
            if (e.containsKey(key)) e.put(key,stackList(e.get(key),from,target,depth));
        for (String key : List.of("Item","body_armor_item","SaddleItem","ArmorItem","DecorItem","Trident","saddle"))
            if (e.containsKey(key)) e.put(key,mapStack(e.get(key),from,target,depth));
        if (e.get("Passengers") instanceof ListTag passengers)
            e.put("Passengers",listEntities(passengers,from,target,depth,true));
    }
    private static Tag listEntities(ListTag list,int from,int to,int depth,boolean prepare) {
        var out = new ArrayList<Tag>();
        for (Tag value : ChunkSidecarNbt.elements(list)) {
            if (prepare && value instanceof CompoundTag entity) {
                var fields = new LinkedHashMap<>(entity.children());
                prepareEntityItems(fields,from,to,depth + 1); out.add(new CompoundTag(fields));
            } else out.add(prepare ? value : entityMiddle(value,from,to,depth + 1));
        }
        return ChunkSidecarNbt.mixedList(out);
    }
    private static Tag prepareEntity(Tag raw,String item,int from,int target,int depth) {
        if (!(raw instanceof CompoundTag entity)) return raw;
        var fields = new LinkedHashMap<>(entity.children());
        if (!fields.containsKey("id")) {
            String inferred = itemEntityId(item);
            if (!inferred.isEmpty()) fields.put("id",new StringTag(inferred));
        }
        String id = qualified(string(fields.get("id")));
        if (!SIMPLE_ENTITIES.contains(id))
            throw new UnsupportedOperationException("unsupported legacy item entity " + id);
        Tag fixed = HistoricalEraPipeline.entity(new CompoundTag(fields),from,target);
        var out = new LinkedHashMap<>(((CompoundTag)fixed).children());
        prepareEntityItems(out,from,target,depth + 1);
        return new CompoundTag(out);
    }
    private static Tag prepareBlock(Tag raw,String item,int from,int target,int depth) {
        if (!(raw instanceof CompoundTag block)) return raw;
        var fields = new LinkedHashMap<>(block.children());
        String inferred = itemBlockId(item);
        if (!inferred.isEmpty()) fields.put("id",new StringTag(inferred));
        String id = qualified(string(fields.get("id")));
        if (!CONTAINERS.contains(id) && !Set.of("minecraft:banner","minecraft:skull","minecraft:beehive").contains(id))
            throw new UnsupportedOperationException("unsupported legacy item block entity " + id);
        CompoundTag fixed = HistoricalEraPipeline.block(new CompoundTag(fields),id,from,target);
        fields = new LinkedHashMap<>(fixed.children());
        if (CONTAINERS.contains(id) && fields.containsKey("Items"))
            fields.put("Items",stackList(fields.get("Items"),from,target,depth));
        String beesKey = fields.containsKey("bees") ? "bees" : "Bees";
        if (id.equals("minecraft:beehive") && fields.get(beesKey) instanceof ListTag bees) {
            var out = new ArrayList<Tag>();
            for (Tag value : ChunkSidecarNbt.elements(bees)) {
                if (!(value instanceof CompoundTag bee)) { out.add(value); continue; }
                var b = new LinkedHashMap<>(bee.children());
                if (b.containsKey("entity_data")) b.put("entity_data",prepareEntity(b.get("entity_data"),"minecraft:bee",from,target,depth + 1));
                if (b.containsKey("EntityData")) b.put("EntityData",prepareEntity(b.get("EntityData"),"minecraft:bee",from,target,depth + 1));
                out.add(new CompoundTag(b));
            }
            fields.put(beesKey,ChunkSidecarNbt.mixedList(out));
        }
        return new CompoundTag(fields);
    }
    private static void food(Map<String,Tag> c) {
        Tag food = c.get("minecraft:food");
        if (food == null) return;
        float seconds = 1.6f;
        var effects = new ArrayList<Tag>();
        if (food instanceof CompoundTag f) {
            var rest = new LinkedHashMap<>(f.children());
            Number n = ChunkSidecarNbt.number(rest.remove("eat_seconds"));
            if (n != null) seconds = n.floatValue();
            move(rest,"using_converts_to",c,"minecraft:use_remainder");
            if (rest.remove("effects") instanceof ListTag list) for (Tag raw : ChunkSidecarNbt.elements(list)) {
                var applied = new ArrayList<Tag>();
                float chance = 1;
                if (raw instanceof CompoundTag e) {
                    if (e.children().containsKey("effect")) applied.add(e.children().get("effect"));
                    Number p = ChunkSidecarNbt.number(e.children().get("probability"));
                    if (p != null) chance = p.floatValue();
                }
                effects.add(new CompoundTag(Map.of("type",new StringTag("minecraft:apply_effects"),
                        "effects",ChunkSidecarNbt.mixedList(applied),"probability",new FloatTag(chance))));
            }
            c.put("minecraft:food",new CompoundTag(rest));
        }
        c.put("minecraft:consumable",new CompoundTag(Map.of("consume_seconds",new FloatTag(seconds),
                "on_consume_effects",ChunkSidecarNbt.mixedList(effects))));
    }
    private static void lock(Map<String,Tag> c) {
        if (!(c.remove("minecraft:lock") instanceof StringTag text) || text.value().isEmpty()) return;
        // The old predicate quotes the name and escapes only quotes and backslashes.
        String escaped = "\"" + text.value().replace("\\","\\\\").replace("\"","\\\"") + "\"";
        c.put("minecraft:lock",new CompoundTag(Map.of("components",
                new CompoundTag(Map.of("minecraft:custom_name",new StringTag(escaped))))));
    }
    private static String translation(Tag raw) {
        if (!(raw instanceof StringTag text)) return "";
        try {
            Object parsed = JsonReader.parseTree(text.value());
            return parsed instanceof Map<?,?> m && m.get("translate") instanceof String key ? key : "";
        } catch (IllegalArgumentException invalid) { return ""; }
    }
    private static void middle(Map<String,Tag> c,String kind,int from,int to) {
        if (crosses(from,to,3825) && (kind.equals("minecraft:white_banner") || kind.equals("minecraft:filled_map"))) {
            String key = translation(c.get("minecraft:custom_name"));
            boolean banner = kind.equals("minecraft:white_banner");
            boolean fits = banner ? key.equals("block.minecraft.ominous_banner") : Set.of("filled_map.buried_treasure",
                    "filled_map.explorer_jungle","filled_map.explorer_swamp","filled_map.mansion","filled_map.monument",
                    "filled_map.trial_chambers","filled_map.village_desert","filled_map.village_plains",
                    "filled_map.village_savanna","filled_map.village_snowy","filled_map.village_taiga").contains(key);
            if (fits) move(c,"minecraft:custom_name",c,"minecraft:item_name");
        }
        if (crosses(from,to,4054) && kind.equals("minecraft:white_banner")
                && translation(c.get("minecraft:item_name")).equals("block.minecraft.ominous_banner")) {
            c.put("minecraft:item_name",new StringTag("{\"translate\":\"block.minecraft.ominous_banner\"}"));
            c.put("minecraft:rarity",new StringTag("uncommon"));
        }
        if (crosses(from,to,4059)) food(c);
        if (crosses(from,to,4064) && c.remove("minecraft:fire_resistant") != null)
            c.put("minecraft:damage_resistant",new CompoundTag(Map.of("types",new StringTag("#minecraft:is_fire"))));
        if (crosses(from,to,4068)) lock(c);
        if (crosses(from,to,4175)) {
            Tag value = c.remove("minecraft:custom_model_data");
            if (value != null) {
                Number n = ChunkSidecarNbt.number(value);
                c.put("minecraft:custom_model_data",new CompoundTag(Map.of("floats",
                        ChunkSidecarNbt.mixedList(List.of(new FloatTag(n == null ? 0 : n.floatValue()))))));
            }
        }
        if (crosses(from,to,4176) && c.get("minecraft:lock") instanceof CompoundTag lock
                && lock.children().size() == 1 && lock.children().get("components") instanceof CompoundTag components
                && components.children().size() == 1
                && new StringTag("\"\"").equals(components.children().get("minecraft:custom_name")))
            c.remove("minecraft:lock");
        var attributes = new LinkedHashMap<>(HistoricalItemAttributes.upgrade(c,from,to));
        c.clear(); c.putAll(attributes);
        var tooltips = new LinkedHashMap<>(HistoricalItemTooltips.upgrade(c,from,to));
        c.clear(); c.putAll(tooltips);
        var texts = new LinkedHashMap<>(HistoricalItemText.components(c,from,to));
        c.clear(); c.putAll(texts);
    }

    private static void inline(Map<String,Tag> m,String x,String y,String z,String key) {
        Number a = ChunkSidecarNbt.number(m.get(x)), b = ChunkSidecarNbt.number(m.get(y)), c = ChunkSidecarNbt.number(m.get(z));
        if (a == null || b == null || c == null) return;
        m.remove(x); m.remove(y); m.remove(z);
        m.put(key,new IntArrayTag(new int[]{a.intValue(),b.intValue(),c.intValue()}));
    }
    private static Tag entityMiddle(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag entity)) throw new UnsupportedOperationException("untyped entity component");
        String id = qualified(string(entity.children().get("id")));
        if (!SIMPLE_ENTITIES.contains(id)) throw new UnsupportedOperationException("unsupported entity component " + id);
        if (from == to) return raw;
        for (String key : entity.children().keySet())
            if (!SIMPLE_ENTITY_FIELDS.contains(key))
                throw new UnsupportedOperationException("entity component " + id + " requires field stage " + key);
        var m = new LinkedHashMap<>(entity.children());
        if (m.containsKey("CustomName")) m.put("CustomName",HistoricalItemText.text(m.get("CustomName"),from,to));
        for (String key : List.of("HandItems","ArmorItems"))
            if (m.containsKey(key)) m.put(key,stackList(m.get(key),from,to,depth));
        for (String key : List.of("Item","body_armor_item","SaddleItem","saddle"))
            if (m.containsKey(key)) m.put(key,mapStack(m.get(key),from,to,depth));
        if (m.get("equipment") instanceof CompoundTag gear) {
            var slots = new LinkedHashMap<>(gear.children());
            for (String key : List.of("mainhand","offhand","feet","legs","chest","head","body","saddle"))
                if (slots.containsKey(key)) slots.put(key,mapStack(slots.get(key),from,to,depth));
            m.put("equipment",new CompoundTag(slots));
        }
        if (m.get("Passengers") instanceof ListTag passengers)
            m.put("Passengers",listEntities(passengers,from,to,depth,false));
        CompoundTag attrs = HistoricalAttributeFix.upgrade(new CompoundTag(m),id,from,to);
        CompoundTag equipped = HistoricalEquipmentFix.entity(attrs,id,from,to,java.util.function.UnaryOperator.identity());
        m = new LinkedHashMap<>(equipped.children());
        if (crosses(from,to,4303) && m.containsKey("FallDistance")) {
            Number distance = ChunkSidecarNbt.number(m.remove("FallDistance"));
            m.put("fall_distance",new DoubleTag(distance == null ? 0 : distance.floatValue()));
        }
        if (crosses(from,to,4314)) {
            inline(m,"SleepingX","SleepingY","SleepingZ","sleeping_pos");
            if (Set.of("minecraft:item_frame","minecraft:glow_item_frame","minecraft:painting").contains(id))
                inline(m,"TileX","TileY","TileZ","block_pos");
        }
        if (crosses(from,to,4424) && m.get("locator_bar_icon") instanceof CompoundTag icon) {
            var v = new LinkedHashMap<>(icon.children()); v.put("style",new StringTag("minecraft:default"));
            m.put("locator_bar_icon",new CompoundTag(v));
        }
        return new CompoundTag(m);
    }
    private static Tag blockMiddle(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical block entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag block)) throw new UnsupportedOperationException("untyped block entity component");
        String id = qualified(string(block.children().get("id")));
        if (!CONTAINERS.contains(id) && !Set.of("minecraft:banner","minecraft:skull","minecraft:beehive").contains(id))
            throw new UnsupportedOperationException("unsupported block entity component " + id);
        if (from == to) return raw;
        CompoundTag fixed = from < 3825 ? HistoricalBlockFormatFix.block(block,id,Math.max(from,3814),Math.min(to,3825)) : block;
        var m = new LinkedHashMap<>(fixed.children());
        if (m.containsKey("CustomName") && Set.of("minecraft:banner","minecraft:brewing_stand","minecraft:chest",
                "minecraft:trapped_chest","minecraft:dispenser","minecraft:dropper","minecraft:furnace",
                "minecraft:hopper","minecraft:shulker_box","minecraft:barrel","minecraft:smoker",
                "minecraft:blast_furnace","minecraft:campfire","minecraft:crafter").contains(id))
            m.put("CustomName",HistoricalItemText.text(m.get("CustomName"),from,to));
        if (CONTAINERS.contains(id) && m.containsKey("Items"))
            m.put("Items",stackList(m.get("Items"),from,to,depth));
        if (id.equals("minecraft:beehive") && m.get("bees") instanceof ListTag bees) {
            var out = new ArrayList<Tag>();
            for (Tag rawBee : ChunkSidecarNbt.elements(bees)) {
                if (!(rawBee instanceof CompoundTag bee)) { out.add(rawBee); continue; }
                var b = new LinkedHashMap<>(bee.children());
                if (b.containsKey("entity_data")) b.put("entity_data",entityMiddle(b.get("entity_data"),from,to,depth + 1));
                out.add(new CompoundTag(b));
            }
            m.put("bees",ChunkSidecarNbt.mixedList(out));
        }
        if (crosses(from,to,4068) && m.containsKey("Lock")) {
            var lock = new LinkedHashMap<String,Tag>(); lock.put("minecraft:lock",m.remove("Lock"));
            lock(lock);
            if (lock.containsKey("minecraft:lock")) m.put("lock",lock.get("minecraft:lock"));
        }
        if (crosses(from,to,4176) && m.get("lock") instanceof CompoundTag l) {
            if (l.children().size() == 1 && l.children().get("components") instanceof CompoundTag comps
                    && comps.children().size() == 1
                    && new StringTag("\"\"").equals(comps.children().get("minecraft:custom_name"))) m.remove("lock");
        }
        if (crosses(from,to,4181) && Set.of("minecraft:furnace","minecraft:smoker","minecraft:blast_furnace").contains(id)) {
            Tag cook = m.remove("CookTime"), total = m.remove("CookTimeTotal"), burn = m.remove("BurnTime");
            if (cook != null) m.put("cooking_time_spent",cook);
            if (total != null) m.put("cooking_total_time",total);
            if (burn != null) m.put("lit_time_remaining",burn);
            if (m.containsKey("lit_time_remaining")) m.put("lit_total_time",m.get("lit_time_remaining"));
        }
        for (String key : m.keySet())
            if (!Set.of("id","x","y","z","keepPacked","cooking_time_spent","cooking_total_time",
                    "lit_time_remaining","lit_total_time","CookTime","CookTimeTotal","BurnTime","profile",
                    "Items","bees","lock","Lock","CustomName").contains(key))
                throw new UnsupportedOperationException("block entity component " + id + " requires field stage " + key);
        return new CompoundTag(m);
    }

    private static void itemVariant(Map<String,Tag> c,String kind,int from,int to) {
        if (!crosses(from,to,4299)) return;
        if (kind.equals("minecraft:painting") && c.get("minecraft:entity_data") instanceof CompoundTag entity
                && new StringTag("minecraft:painting").equals(entity.children().get("id"))) {
            var rest = new LinkedHashMap<>(entity.children());
            move(rest,"variant",c,"minecraft:painting/variant");
            if (rest.size() <= 1) c.remove("minecraft:entity_data");
            else c.put("minecraft:entity_data",new CompoundTag(rest));
        }
        if (!Set.of("minecraft:salmon_bucket","minecraft:axolotl_bucket","minecraft:tropical_fish_bucket").contains(kind)
                || !(c.get("minecraft:bucket_entity_data") instanceof CompoundTag bucket)) return;
        var rest = new LinkedHashMap<>(bucket.children());
        if (kind.equals("minecraft:salmon_bucket")) move(rest,"type",c,"minecraft:salmon/size");
        else {
            boolean axolotl = kind.equals("minecraft:axolotl_bucket");
            String key = axolotl ? "Variant" : "BucketVariantTag";
            Number value = ChunkSidecarNbt.number(rest.get(key));
            if (value != null) {
                rest.remove(key); int packed = value.intValue();
                if (axolotl) {
                    String[] names = {"lucy","wild","gold","cyan","blue"};
                    c.put("minecraft:axolotl/variant",new StringTag(names[packed >= 1 && packed <= 4 ? packed : 0]));
                } else {
                    String pattern = switch (packed & 65535) {
                        case 1 -> "flopper"; case 256 -> "sunstreak"; case 257 -> "stripey";
                        case 512 -> "snooper"; case 513 -> "glitter"; case 768 -> "dasher";
                        case 769 -> "blockfish"; case 1024 -> "brinely"; case 1025 -> "betty";
                        case 1280 -> "spotty"; case 1281 -> "clayfish"; default -> "kob";
                    };
                    c.put("minecraft:tropical_fish/pattern",new StringTag(pattern));
                    int base = (packed >> 16) & 255, color = (packed >> 24) & 255;
                    c.put("minecraft:tropical_fish/base_color",new StringTag(COLORS.get(base < 16 ? base : 0)));
                    c.put("minecraft:tropical_fish/pattern_color",new StringTag(COLORS.get(color < 16 ? color : 0)));
                }
            }
        }
        c.put("minecraft:bucket_entity_data",new CompoundTag(rest));
    }

    private static CompoundTag selected(CompoundTag input,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical item tree exceeds depth budget");
        if (to == from) return input;
        CompoundTag result = input;
        if (from < 3819) {
            // Bring the selected legacy fields to the componentization boundary first.
            if (from < 3814) result = HistoricalEraPipeline.item(result,from,Math.min(to,3814));
            // V99 reads both lists and the typed entity tags before the containing stack is
            // componentized, regardless of the item's ID.
            if (result.children().get("tag") instanceof CompoundTag tag) {
                var t = new LinkedHashMap<>(tag.children());
                String kind = qualified(string(result.children().get("id")));
                int boundary = Math.min(to,3819);
                for (String key : List.of("Items","ChargedProjectiles"))
                    if (t.containsKey(key)) t.put(key,stackList(t.get(key),from,boundary,depth));
                if (t.containsKey("EntityTag")) t.put("EntityTag",prepareEntity(t.get("EntityTag"),kind,from,boundary,depth + 1));
                if (t.containsKey("BlockEntityTag")) t.put("BlockEntityTag",prepareBlock(t.get("BlockEntityTag"),kind,from,boundary,depth + 1));
                var fields = new LinkedHashMap<>(result.children());
                fields.put("tag",new CompoundTag(t)); result = new CompoundTag(fields);
            }
            if (to < 3819) return result;
            result = componentize(result);
            from = 3819;
        }
        if (from >= 4769) {
            if (to <= from) return result;
            return (CompoundTag)HistoricalModernData.item(result,from,to);
        }
        int end = Math.min(to,4769);
        if (result.children().get("components") instanceof CompoundTag components) {
            var c = new LinkedHashMap<>(components.children());
            if (end > from) {
                middle(c,qualified(string(result.children().get("id"))),from,end);
                if (c.containsKey("minecraft:entity_data"))
                    c.put("minecraft:entity_data",entityMiddle(c.get("minecraft:entity_data"),from,end,depth + 1));
                if (c.containsKey("minecraft:block_entity_data"))
                    c.put("minecraft:block_entity_data",blockMiddle(c.get("minecraft:block_entity_data"),from,end,depth + 1));
                if (c.get("minecraft:bees") instanceof ListTag bees) {
                    var out = new ArrayList<Tag>();
                    for (Tag raw : ChunkSidecarNbt.elements(bees)) {
                        if (!(raw instanceof CompoundTag bee)) { out.add(raw); continue; }
                        var b = new LinkedHashMap<>(bee.children());
                        if (b.containsKey("entity_data")) b.put("entity_data",entityMiddle(b.get("entity_data"),from,end,depth + 1));
                        out.add(new CompoundTag(b));
                    }
                    c.put("minecraft:bees",ChunkSidecarNbt.mixedList(out));
                }
                if (c.get("minecraft:container") instanceof ListTag slots) {
                    var out = new ArrayList<Tag>();
                    for (Tag raw : ChunkSidecarNbt.elements(slots)) {
                        if (!(raw instanceof CompoundTag slot)) { out.add(raw); continue; }
                        var s = new LinkedHashMap<>(slot.children());
                        if (s.containsKey("item")) s.put("item",mapStack(s.get("item"),from,end,depth));
                        out.add(new CompoundTag(s));
                    }
                    c.put("minecraft:container",ChunkSidecarNbt.mixedList(out));
                }
                for (String key : List.of("minecraft:bundle_contents","minecraft:charged_projectiles"))
                    if (c.containsKey(key)) c.put(key,stackList(c.get(key),from,end,depth));
                if (c.containsKey("minecraft:use_remainder"))
                    c.put("minecraft:use_remainder",mapStack(c.get("minecraft:use_remainder"),from,end,depth));
                if (c.get("minecraft:food") instanceof CompoundTag food && food.children().containsKey("using_converts_to")) {
                    var f = new LinkedHashMap<>(food.children());
                    f.put("using_converts_to",mapStack(f.get("using_converts_to"),from,end,depth));
                    c.put("minecraft:food",new CompoundTag(f));
                }
                itemVariant(c,qualified(string(result.children().get("id"))),from,end);
                // Before 4996 pot decorations are item IDs, not item stacks.
            }
            var fields = new LinkedHashMap<>(result.children());
            fields.put("components",new CompoundTag(c)); result = new CompoundTag(fields);
        }
        return to > 4769 ? (CompoundTag)HistoricalModernData.item(result,4769,to) : result;
    }

    /**
     * Apply the selected item stages through the requested version. Unsupported typed subtrees
     * throw before any result is returned. Other historical fixes remain the caller's responsibility.
     */
    public static CompoundTag selectedStages(CompoundTag input,int from,int to) {
        if (from < 1519 || to < from || to > MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("outside the selected item stages");
        return selected(input,from,to,0);
    }
}
