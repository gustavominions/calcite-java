package calcite.world;

// Typed paths from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.UnaryOperator;

/** Historical template fields, without admitting a template or changing its source version. */
public final class HistoricalStructureData {
    private HistoricalStructureData() {}

    public static final class UnloadableTemplate extends IllegalArgumentException {
        private UnloadableTemplate(String message) { super(message); }
    }

    public static CompoundTag upgrade(CompoundTag root,int from,int to) {
        if (from < HistoricalEarlyData.FIRST || to < from || to > MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("outside the historical template schema range");
        if (from == to) return root;
        requireReadableEntities(root,from,to);
        var m = new LinkedHashMap<>(root.children());
        if (m.get("blocks") instanceof ListTag blocks)
            m.put("blocks",map(blocks,entry -> entry(entry,v -> {
                if (from >= HistoricalEarlyData.LAST) return spawnRemainder(v,block(v,from,to),from,to);
                if (!HistoricalEarlyData.readsBlock(v,from)) return v;
                int middle = Math.min(to,HistoricalEarlyData.LAST);
                Tag changed;
                try { changed = HistoricalEarlyData.block(v,from,middle,0); }
                catch (HistoricalEarlyData.RecordFailure failure) {
                    throw new UnloadableTemplate(failure.getMessage());
                }
                return middle == to ? changed : spawnRemainder(v,block(changed,middle,to),from,to);
            },from,to,true)));
        if (m.get("entities") instanceof ListTag entities)
            m.put("entities",map(entities,entry -> entry(entry,v -> {
                if (from >= HistoricalEarlyData.LAST) {
                    Tag migrated = from >= 1519 ? HistoricalEntitySidecarFix.entity(v,from,to,0)
                            : HistoricalEraPipeline.entityWithItems(v,from,to);
                    if (from >= 1519) return migrated;
                    if (from >= 4301 || to < 4301 || !(v instanceof CompoundTag old)
                            || !(migrated instanceof CompoundTag current) || !stableGear(old)) return migrated;
                    var fields = new LinkedHashMap<>(current.children());
                    for (String key : List.of("HandItems","ArmorItems")) if (old.children().containsKey(key))
                        fields.put(key,old.children().get(key));
                    return new CompoundTag(fields);
                }
                if (unreadEarlyEntity(v,from)) return v;
                int middle=Math.min(to,HistoricalEarlyData.LAST);
                Tag changed;
                try { changed=HistoricalEarlyData.entity(v,from,middle,0); }
                catch (HistoricalEarlyData.RecordFailure failure) {
                    throw new UnloadableTemplate(failure.getMessage());
                }
                if (middle==to) return changed;
                changed=HistoricalEraPipeline.entityWithItems(changed,middle,to);
                if (to<4301 || HistoricalEquipmentReread.keepsMigratedSlots(changed,to)
                        || !(v instanceof CompoundTag old) || !(changed instanceof CompoundTag upgraded)) return changed;
                // The early schema read leaves the old equipment list in the choice remainder.
                // The new equipment slots use the migrated stacks; the old named fields keep the read values.
                var fields = new LinkedHashMap<>(upgraded.children());
                for (String key : List.of("HandItems","ArmorItems")) {
                    if (old.children().containsKey(key)) fields.put(key,old.children().get(key));
                    else if (from < 100 && old.children().get("Equipment") instanceof ListTag) fields.remove(key);
                }
                return new CompoundTag(fields);
            },from,to,false)));
        if (m.get("palette") instanceof ListTag palette) m.put("palette",palette(palette,from,to));
        if (m.get("palettes") instanceof ListTag palettes)
            m.put("palettes",map(palettes,p -> p instanceof ListTag list ? palette(list,from,to) : p));
        CompoundTag fixed = m.equals(root.children()) ? root : new CompoundTag(m);
        return from < HistoricalEarlyData.LAST ? (CompoundTag)HistoricalEarlyData.stripItemMarks(fixed) : fixed;
    }

    private static Tag spawnRemainder(Tag original,Tag migrated,int from,int to) {
        if (from >= 4301 || to < 4301 || !(original instanceof CompoundTag before)
                || !(migrated instanceof CompoundTag after)
                || !(before.children().get("SpawnData") instanceof CompoundTag read)
                || !(after.children().get("SpawnData") instanceof CompoundTag data)
                || !new StringTag("minecraft:mob_spawner").equals(after.children().get("id"))
                || !(data.children().get("entity") instanceof CompoundTag entity)
                || !new StringTag("minecraft:zombie").equals(entity.children().get("id"))) return migrated;
        if (from >= 2831) {
            if (!(read.children().get("entity") instanceof CompoundTag old)) return migrated;
            read = old;
        }
        if (!(read.children().get("id") instanceof StringTag name)
                || !List.of("Zombie","zombie",":zombie","minecraft:zombie").contains(name.value())) return migrated;
        var fields = new LinkedHashMap<>(entity.children());
        // The spawner puts the typed entity into a wrapper, but its pre-slot read values remain.
        for (String key : List.of("HandItems","ArmorItems"))
            if (read.children().containsKey(key)) fields.put(key,read.children().get(key));
        if (fields.equals(entity.children())) return migrated;
        var wrapped = new LinkedHashMap<>(data.children());
        wrapped.put("entity",new CompoundTag(fields));
        var block = new LinkedHashMap<>(after.children());
        block.put("SpawnData",new CompoundTag(wrapped));
        return new CompoundTag(block);
    }

    /** Validate the owned typed fields even when a sibling choice has no Java reader. */
    public static void requireReadableEntities(CompoundTag root,int from,int to) {
        if (from < HistoricalEarlyData.FIRST || !(root.children().get("entities") instanceof ListTag entities)) return;
        for (Tag raw : ChunkSidecarNbt.elements(entities)) {
            if (!(raw instanceof CompoundTag entry) || !(entry.children().get("nbt") instanceof CompoundTag entity))
                continue;
            if (HistoricalEquipmentReread.failsEmptyName(entity,from,to))
                throw new UnloadableTemplate("empty entity name reread cannot write a nameable item block entity");
            if (from >= HistoricalEarlyData.LAST || to < 4290 || !HistoricalEarlyData.readsEntity(entity,from)
                    || !(entity.children().get("id") instanceof StringTag kind)
                    || !List.of("Item","ItemFrame","item","item_frame",":item",":item_frame",
                            "minecraft:item","minecraft:item_frame").contains(kind.value())
                    || !(entity.children().get("Item") instanceof CompoundTag stack)
                    || ChunkSidecarNbt.number(stack.children().get("Count")) == null
                    || !(stack.children().get("id") instanceof StringTag id)
                    || !List.of("written_book",":written_book","minecraft:written_book").contains(id.value())
                    || !(stack.children().get("tag") instanceof CompoundTag tag)
                    || !(tag.children().get("pages") instanceof ListTag)) continue;

            var early = (CompoundTag)HistoricalEarlyData.item(stack,from,HistoricalEarlyData.LAST);
            // A raw written page becomes a text component at 4290, while its title stays a string.
            var migratedTag = (CompoundTag)early.children().get("tag");
            for (Tag page : ChunkSidecarNbt.elements(migratedTag.children().get("pages"))) {
                if (HistoricalItemText.rejectedPrimitive(page,3819,to))
                    throw new UnloadableTemplate("written book page does not read as a text component");
            }
        }
    }

    private static Tag block(Tag raw,int from,int to) {
        try { return HistoricalEraPipeline.blockWithItems(raw,from,to); }
        catch (HistoricalSignFix.UnreadableSign failure) { throw new UnloadableTemplate(failure.getMessage()); }
    }

    public static boolean stockChoice(Tag tag) {
        if (!(tag instanceof CompoundTag record) || record.children().containsKey("calcite:unread")
                || !(record.children().get("id") instanceof StringTag name)) return false;
        String id = name.value();
        return HistoricalFlattenedEntities.registered(id.startsWith(":") ? "minecraft"+id
                : id.indexOf(':') >= 0 ? id : "minecraft:"+id);
    }

    public static boolean stableGear(Tag tag) {
        return tag instanceof CompoundTag record && record.children().get("id") instanceof StringTag name
                && List.of("minecraft:armor_stand","minecraft:zombie","minecraft:zombie_villager",
                        "minecraft:zombie_pigman","minecraft:zombified_piglin").contains(name.value());
    }

    public static boolean supportsPigEquipment(Tag tag,int from) {
        return HistoricalEquipmentReread.supportsPig(tag,from);
    }

    public static boolean supportedEarlyBlock(Tag tag,int from) {
        if (from >= HistoricalEarlyData.LAST
                || !(tag instanceof CompoundTag record) || record.children().containsKey("calcite:unread")
                || !(record.children().get("id") instanceof StringTag name)) return false;
        String id = name.value();
        String qualified = id.startsWith(":") ? "minecraft"+id : id.indexOf(':') < 0 ? "minecraft:"+id : id;
        return HistoricalEarlyData.readsBlock(tag,from) || HistoricalEarlyTables.BLOCKS.containsKey(id)
                || HistoricalFlattenedEntities.knownBlock(qualified,HistoricalEarlyData.LAST);
    }

    public static boolean readsEarlyEntity(Tag tag,int from) {
        return from < HistoricalEarlyData.LAST && HistoricalEarlyData.readsEntity(tag,from);
    }

    /** A registered entity spelling that was not yet, or no longer, a source-schema choice. */
    public static boolean unreadEarlyEntity(Tag tag,int from) {
        if (from >= HistoricalEarlyData.LAST || HistoricalEarlyData.readsEntity(tag,from)
                || !(tag instanceof CompoundTag record) || record.children().containsKey("calcite:unread")
                || !(record.children().get("id") instanceof StringTag name))
            return false;
        String id = name.value();
        String qualified = id.startsWith(":") ? "minecraft"+id : id.indexOf(':') < 0 ? "minecraft:"+id : id;
        return HistoricalEarlyTables.ENTITIES.containsKey(id) || HistoricalFlattenedEntities.registered(id)
                || HistoricalFlattenedEntities.known(qualified,705);
    }

    private static Tag entry(Tag raw,UnaryOperator<Tag> fix,int from,int to,boolean block) {
        if (!(raw instanceof CompoundTag entry) || !entry.children().containsKey("nbt")) return raw;
        Tag nbt = entry.children().get("nbt");
        Tag migrated = fix.apply(nbt);
        boolean removed = false;
        if (block && (from >= HistoricalEarlyData.LAST || HistoricalEarlyData.readsBlock(nbt,from))
                && migrated instanceof CompoundTag typed && typed.children().get("id") instanceof StringTag id) {
            String name = id.value();
            if (name.startsWith("minecraft:")) name = name.substring("minecraft:".length());
            else if (name.startsWith(":")) name = name.substring(1);
            removed = from < 4885 && to >= 4885 && name.equals("bed")
                    || from*10 < 14515 && to*10 >= 14515 && (name.equals("flower_pot") || name.equals("noteblock"));
        }
        if (!removed && nbt.equals(migrated)) return raw;
        var m = new LinkedHashMap<>(entry.children());
        if (removed) m.remove("nbt");
        else m.put("nbt",migrated);
        return new CompoundTag(m);
    }

    private static Tag palette(ListTag states,int from,int to) {
        return map(states,v -> v instanceof CompoundTag state
                ? HistoricalBlockState.upgradeBetween(state,from*10,to*10) : v);
    }

    private static Tag map(ListTag list,UnaryOperator<Tag> fix) {
        List<Tag> before = ChunkSidecarNbt.elements(list);
        var after = before.stream().map(fix).toList();
        return before.equals(after) ? list : ChunkSidecarNbt.mixedList(after);
    }
}
