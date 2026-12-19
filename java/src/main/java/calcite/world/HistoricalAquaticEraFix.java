package calcite.world;

// Selected typed stages from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Selected 2702–3209 rules on typed entities, spawners, signs and legacy item stacks.
 * The caller composes other stages and nested item types separately. No version stamp is changed.
 */
public final class HistoricalAquaticEraFix {
    public static final class UnloadableEntity extends IllegalArgumentException {
        private UnloadableEntity(String message) { super(message); }
    }
    private HistoricalAquaticEraFix() {}
    private static final List<String> CATS = List.of("tabby","black","red","siamese","british",
            "calico","persian","ragdoll","white","jellie","all_black");
    private static final List<String> FROGS = List.of("temperate","warm","cold");
    private static final List<String> HORNS = List.of("ponder","sing","seek","feel","admire","call","yearn","dream");
    private static final Set<String> EGGS = Set.of("bat","blaze","cave_spider","chicken","cow","creeper","donkey",
            "elder_guardian","ender_dragon","enderman","endermite","evocation_illager","ghast","guardian","horse",
            "husk","iron_golem","llama","magma_cube","mooshroom","mule","ocelot","pufferfish","parrot","pig",
            "polar_bear","rabbit","sheep","shulker","silverfish","skeleton","skeleton_horse","slime","snow_golem",
            "spider","squid","stray","turtle","vex","villager","vindication_illager","witch","wither",
            "wither_skeleton","wolf","zombie","zombie_horse","zombie_pigman","zombie_villager");

    private static void range(int from,int to) {
        if (from < 2537 || to > 3209 || to < from)
            throw new IllegalArgumentException("outside the aquatic-era field stages");
    }
    private static boolean crosses(int from,int to,int step) { return from < step && to >= step; }
    private static String string(Tag value,String fallback) {
        return value instanceof StringTag s ? s.value() : fallback;
    }
    private static String qualified(String name) {
        return name.startsWith(":") ? "minecraft" + name : name.indexOf(':') < 0 ? "minecraft:" + name : name;
    }
    private static Integer integer(Tag value) {
        Number n = ChunkSidecarNbt.number(value);
        return n == null ? null : n.intValue();
    }
    private static void rename(Map<String,Tag> fields,String from,String to) {
        Tag value = fields.remove(from);
        if (value != null) fields.put(to,value);
    }
    private static void field(Map<String,Tag> fields,String key,UnaryOperator<Tag> fix) {
        if (fields.containsKey(key)) fields.put(key,fix.apply(fields.get(key)));
    }
    private static Tag list(Tag raw,UnaryOperator<Tag> fix) {
        if (!(raw instanceof ListTag values)) return raw;
        return ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(values).stream().map(fix).toList());
    }
    private static boolean hasId(Tag raw) {
        return raw instanceof CompoundTag c && c.children().get("id") instanceof StringTag
                && !c.children().containsKey("calcite:unread");
    }

    /** Apply selected entity rules, recursively visiting typed passengers and spawner entities. */
    public static Tag entity(Tag input,int from,int to) {
        range(from,to);
        return entity(input,from,to,0);
    }
    private static Tag entity(Tag input,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!hasId(input)) return input;
        CompoundTag entity = (CompoundTag)input;
        String kind = qualified(string(entity.children().get("id"),""));
        if (!HistoricalEntityIds.ALL.contains(kind) && !kind.equals("minecraft:spawner_minecart")) return input;
        var fields = new LinkedHashMap<>(entity.children());
        if (crosses(from,to,2702) && Set.of("minecraft:arrow","minecraft:spectral_arrow","minecraft:trident").contains(kind)
                && !fields.containsKey("pickup")) {
            Number player = ChunkSidecarNbt.number(fields.get("player"));
            fields.put("pickup",new ByteTag((byte)(player == null || player.doubleValue() != 0 ? 1 : 0)));
            fields.remove("player");
        }
        if (kind.equals("minecraft:spawner_minecart")) spawner(fields,from,to,depth + 1);
        if (crosses(from,to,3086) && kind.equals("minecraft:cat") && fields.containsKey("CatType")) {
            Tag value = fields.get("CatType");
            Integer n = integer(value);
            fields.put("variant",n == null ? value : new StringTag("minecraft:" + CATS.get(n >= 0 && n < CATS.size() ? n : 0)));
        }
        if (crosses(from,to,3087) && kind.equals("minecraft:frog") && fields.containsKey("Variant")) {
            Tag value = fields.get("Variant");
            Integer n = integer(value);
            if (n != null && (n < 0 || n >= FROGS.size()))
                throw new UnloadableEntity("Cannot invoke \"String.isEmpty()\" because \"data\" is null");
            fields.put("variant",n == null ? value : new StringTag("minecraft:" + FROGS.get(n)));
        }
        if (crosses(from,to,3090) && kind.equals("minecraft:painting")) {
            rename(fields,"Motive","variant"); rename(fields,"Facing","facing");
        }
        if (crosses(from,to,3093) && kind.equals("minecraft:goat")) {
            fields.put("HasLeftHorn",new ByteTag((byte)1)); fields.put("HasRightHorn",new ByteTag((byte)1));
        }
        if (crosses(from,to,3097) && kind.equals("minecraft:cat")
                && new StringTag("minecraft:british").equals(fields.get("variant")))
            fields.put("variant",new StringTag("minecraft:british_shorthair"));
        field(fields,"Passengers",v -> {
            if (!(v instanceof ListTag l) || !ChunkSidecarNbt.elements(l).stream().allMatch(HistoricalAquaticEraFix::hasId))
                return v;
            return list(v,x -> entity(x,from,to,depth + 1));
        });
        return fields.equals(entity.children()) ? entity : new CompoundTag(fields);
    }

    /** Apply the selected rules to a mob spawner block entity. */
    public static CompoundTag block(CompoundTag input,String blockId,int from,int to) {
        range(from,to);
        String kind = qualified(blockId);
        var fields = new LinkedHashMap<>(input.children());
        if (kind.equals("minecraft:mob_spawner")) spawner(fields,from,to,0);
        if (crosses(from,to,3097) && kind.equals("minecraft:sign"))
            for (int i = 1; i <= 4; i++) fields.remove("FilteredText" + i);
        return fields.equals(input.children()) ? input : new CompoundTag(fields);
    }

    private static Tag nestedEntity(Tag raw,int from,int to,int depth) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        field(m,"entity",v -> entity(v,from,to,depth + 1));
        return new CompoundTag(m);
    }
    private static void spawner(Map<String,Tag> fields,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical spawner tree exceeds depth budget");
        boolean old = from < 2831;
        if (old) {
            if (HistoricalEraPipeline.readsEntity(fields.get("SpawnData"),from)) {
                Tag value = entity(fields.get("SpawnData"),from,to,depth + 1);
                fields.put("SpawnData",crosses(from,to,2831) ? new CompoundTag(Map.of("entity",value)) : value);
            }
            Tag raw = fields.get("SpawnPotentials");
            if (raw instanceof ListTag entries && ChunkSidecarNbt.elements(entries).stream().allMatch(v ->
                    v instanceof CompoundTag c && HistoricalEraPipeline.readsEntity(c.children().get("Entity"),from))) {
                fields.put("SpawnPotentials",list(raw,v -> {
                    var entry = new LinkedHashMap<>(((CompoundTag)v).children());
                    Tag mob = entity(entry.get("Entity"),from,to,depth + 1);
                    if (!crosses(from,to,2831)) {
                        entry.put("Entity",mob);
                        return new CompoundTag(entry);
                    }
                    int weight = entry.containsKey("Weight") && integer(entry.get("Weight")) != null
                            ? integer(entry.get("Weight")) : 1;
                    entry.remove("Entity"); entry.remove("Weight"); entry.put("entity",mob);
                    return new CompoundTag(Map.of("data",new CompoundTag(entry),"weight",new IntTag(weight)));
                }));
            }
        } else {
            field(fields,"SpawnData",v -> nestedEntity(v,from,to,depth));
            field(fields,"SpawnPotentials",v -> list(v,x -> {
                if (!(x instanceof CompoundTag c)) return x;
                var e = new LinkedHashMap<>(c.children());
                field(e,"data",d -> nestedEntity(d,from,to,depth));
                return new CompoundTag(e);
            }));
        }
    }

    /** The full legacy stack, before item componentization. */
    public static CompoundTag item(CompoundTag input,int from,int to) {
        range(from,to);
        var fields = new LinkedHashMap<>(input.children());
        String kind = qualified(string(fields.get("id"),""));
        if (crosses(from,to,3094) && kind.equals("minecraft:goat_horn")
                && fields.get("tag") instanceof CompoundTag tag) {
            var t = new LinkedHashMap<>(tag.children());
            Integer variant = integer(t.remove("SoundVariant"));
            int n = variant == null || variant < 0 || variant >= HORNS.size() ? 0 : variant;
            t.put("instrument",new StringTag("minecraft:" + HORNS.get(n) + "_goat_horn"));
            fields.put("tag",new CompoundTag(t));
        }
        if (crosses(from,to,3097) && Set.of("minecraft:writable_book","minecraft:written_book").contains(kind)
                && fields.get("tag") instanceof CompoundTag tag) {
            var t = new LinkedHashMap<>(tag.children());
            t.remove("filtered_title"); t.remove("filtered_pages"); fields.put("tag",new CompoundTag(t));
        }
        if (crosses(from,to,3209) && kind.equals("minecraft:pig_spawn_egg")
                && fields.get("tag") instanceof CompoundTag tag
                && tag.children().get("EntityTag") instanceof CompoundTag mob
                && mob.children().get("id") instanceof StringTag id) {
            String name = qualified(id.value());
            String bare = name.startsWith("minecraft:") ? name.substring(10) : "";
            fields.put("id",new StringTag("minecraft:" + (EGGS.contains(bare) ? bare : "pig") + "_spawn_egg"));
        }
        return fields.equals(input.children()) ? input : new CompoundTag(fields);
    }
}
