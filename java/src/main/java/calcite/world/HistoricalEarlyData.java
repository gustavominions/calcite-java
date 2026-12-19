package calcite.world;

// Entity and block entity fields from pinned Calcite datafix/early.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class HistoricalEarlyData {
    static final int FIRST = 99;
    static final int LAST = 1343;
    private static final int RIDERS = 135;
    static final String UNREAD_ITEM_BLOCK = "calcite:unread_item_block";
    private static final CompoundTag EMPTY = new CompoundTag(Map.of());
    private static final int[][] FACING = {{0,1},{-1,0},{0,-1},{1,0}};

    static final class RecordFailure extends IllegalArgumentException {
        final String fileFixMessage;
        RecordFailure(String message) { this(message,null); }
        RecordFailure(String message,String fileFixMessage) {
            super(message);
            this.fileFixMessage=fileFixMessage;
        }
    }

    private HistoricalEarlyData() {}

    static CompoundTag chunk(CompoundTag root,int from,int to) {
        if (!(root.children().get("Level") instanceof CompoundTag level)) return root;
        var out = new LinkedHashMap<>(level.children());
        if (out.get("Entities") instanceof ListTag list
                && ChunkSidecarNbt.elements(list).stream().allMatch(v -> readsEntity(v,from)))
            out.put("Entities",entityList(list,from,to,0));
        if (out.get("TileEntities") instanceof ListTag list)
            out.put("TileEntities",mapList(list,v -> block(v,from,to,0)));
        CompoundTag changed = update(level,out);
        if (changed == level) return root;
        var fields = new LinkedHashMap<>(root.children());
        fields.put("Level",changed);
        return new CompoundTag(fields);
    }

    static boolean readsEntity(Tag raw,int from) {
        if (!(raw instanceof CompoundTag c) || c.children().containsKey("calcite:unread")
                || !(c.children().get("id") instanceof StringTag id)) return false;
        return HistoricalFlattenedEntities.known(from < 705 ? id.value() : qualify(id.value()),from);
    }

    private static Tag entityList(ListTag list,int from,int to,int depth) {
        return mapList(list,v -> entity(v,from,to,depth));
    }

    static Tag entity(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (from == to || !readsEntity(raw,from)) return raw;
        var original = (CompoundTag)raw;
        if (from < RIDERS && to > RIDERS)
            return entity(entity(original,from,RIDERS,depth),RIDERS,to,depth);
        var out = new LinkedHashMap<>(original.children());
        String id = text(out.get("id"));
        if (from >= 705) {
            id = qualify(id);
            out.put("id",new StringTag(id));
        }
        var riding = from < RIDERS ? out.get("Riding") : null;
        if (riding != null && readsEntity(riding,from))
            out.put("Riding",entity(riding,from,to,depth + 1));
        else if (from >= RIDERS && out.get("Passengers") instanceof ListTag list)
            out.put("Passengers",entityList(list,from,to,depth + 1));
        if (id.equals("MinecartSpawner") || id.equals("minecraft:spawner_minecart"))
            spawner(out,from,to,depth);
        if ((id.equals("FallingSand") || id.equals("minecraft:falling_block")) && out.containsKey("TileEntityData"))
            out.put("TileEntityData",block(out.get("TileEntityData"),from,to,depth + 1));
        String kind = HistoricalEarlyTables.ENTITIES.getOrDefault(id,id);
        boolean split = crosses(from,to,1000);
        if (split) equipment(out);
        for (String key : List.of("HandItems","ArmorItems")) {
            int origin = split && original.children().get("Equipment") instanceof ListTag ? FIRST : Math.max(100,from);
            stacks(out,key,origin,to,depth);
        }
        if (Set.of("minecraft:villager","minecraft:zombie_villager").contains(kind)) {
            stacks(out,"Inventory",from,to,depth);
            if (out.get("Offers") instanceof CompoundTag offers && offers.children().get("Recipes") instanceof ListTag recipes) {
                var changed = mapList(recipes,v -> {
                    if (!(v instanceof CompoundTag trade)) return v;
                    var fields = new LinkedHashMap<>(trade.children());
                    for (String side : List.of("buy","buyB","sell")) stack(fields,side,from,to,depth);
                    return update(trade,fields);
                });
                var fields = new LinkedHashMap<>(offers.children());
                fields.put("Recipes",changed);
                out.put("Offers",update(offers,fields));
            }
        }
        if (Set.of("minecraft:chest_minecart","minecraft:hopper_minecart","minecraft:donkey","minecraft:mule").contains(kind)
                || id.equals("Minecart") || id.equals("EntityHorse")) stacks(out,"Items",from,to,depth);
        if (kind.equals("minecraft:item") || kind.equals("minecraft:item_frame")) stack(out,"Item",from,to,depth);
        if (id.equals("EntityHorse") || kind.equals("minecraft:horse")) stack(out,"ArmorItem",from,to,depth);
        stack(out,"SaddleItem",from,to,depth);
        entityFields(out,id,from,to);
        if (from < RIDERS && to == RIDERS && readsEntity(riding,from)
                && out.get("Riding") instanceof CompoundTag mount) {
            out.put("Riding",riding);
            return addPassenger(mount,new CompoundTag(out));
        }
        return update(original,out);
    }

    private static CompoundTag addPassenger(CompoundTag mount,CompoundTag passenger) {
        var out = new LinkedHashMap<>(mount.children());
        if (out.get("Passengers") instanceof ListTag list) {
            var children = ChunkSidecarNbt.elements(list);
            if (!children.isEmpty() && children.getFirst() instanceof CompoundTag first)
                passenger = addPassenger(first,passenger);
        }
        out.put("Passengers",new ListTag(10,List.of(passenger)));
        return new CompoundTag(out);
    }

    private static void entityFields(Map<String,Tag> out,String id,int from,int to) {
        if (crosses(from,to,1000)) {
            var chances = ChunkSidecarNbt.elements(out.remove("DropChances"));
            if (chances != null) {
                out.putIfAbsent("HandDropChances",new ListTag(5,List.of(chance(chances,0),new FloatTag(0))));
                out.putIfAbsent("ArmorDropChances",new ListTag(5,
                        List.of(chance(chances,1),chance(chances,2),chance(chances,3),chance(chances,4))));
            }
        }
        if (crosses(from,to,1010) && id.equals("Villager")) out.put("CanPickUpLoot",new ByteTag((byte)1));
        if (crosses(from,to,1070) && id.equals("Minecart")) {
            id = switch (integer(out.remove("Type"))) {
                case 1 -> "MinecartChest";
                case 2 -> "MinecartFurnace";
                default -> "MinecartRideable";
            };
            out.put("id",new StringTag(id));
        }
        if (crosses(from,to,1080) && out.get("UUID") instanceof StringTag value) {
            UUID uuid;
            try { uuid = UUID.fromString(value.value()); }
            catch (IllegalArgumentException malformed) { throw new RecordFailure(malformed.getMessage()); }
            out.remove("UUID");
            out.put("UUIDMost",new LongTag(uuid.getMostSignificantBits()));
            out.put("UUIDLeast",new LongTag(uuid.getLeastSignificantBits()));
        }
        if (crosses(from,to,1090)) {
            if (number(out.get("HealF")) != null) out.put("Health",new FloatTag(floatValue(out.remove("HealF"))));
            else if (number(out.get("Health")) != null) out.put("Health",new FloatTag(floatValue(out.get("Health"))));
        }
        if (crosses(from,to,1100) && id.equals("EntityHorse")
                && !(out.get("SaddleItem") instanceof CompoundTag) && flag(out.get("Saddle"))) {
            out.remove("Saddle");
            out.put("SaddleItem",new CompoundTag(Map.of("id",new StringTag("minecraft:saddle"),
                    "Count",new ByteTag((byte)1),"Damage",new ShortTag((short)0))));
        }
        if (crosses(from,to,1110) && (id.equals("Painting") || id.equals("ItemFrame")))
            facing(out,id.equals("ItemFrame"));
        if (crosses(from,to,1130)) {
            if (zeroList(out.get("HandDropChances"),2)) out.remove("HandDropChances");
            if (zeroList(out.get("ArmorDropChances"),4)) out.remove("ArmorDropChances");
        }
        if (crosses(from,to,1430) && id.equals("TippedArrow")) {
            id = "Arrow";
            out.put("id",new StringTag(id));
        }
        if (crosses(from,to,1470) && id.equals("ArmorStand") && flag(out.get("Silent")) && !flag(out.get("Marker")))
            out.remove("Silent");
        if (crosses(from,to,5020) && id.equals("Zombie") && flag(out.get("IsVillager"))) {
            int profession = integer(out.get("VillagerProfession"));
            out.putIfAbsent("ZombieType",new IntTag(profession >= 0 && profession <= 4 ? profession + 1 : 0));
            out.remove("IsVillager");
        }
        if (crosses(from,to,7000) && id.equals("Guardian") && flag(out.get("Elder"))) id = "ElderGuardian";
        if (crosses(from,to,7010) && id.equals("Skeleton")) {
            int type = integer(out.get("SkeletonType"));
            if (type == 1) id = "WitherSkeleton";
            else if (type == 2) id = "Stray";
        }
        if (crosses(from,to,7020) && id.equals("Zombie")) {
            int type = integer(out.remove("ZombieType"));
            if (type >= 1 && type <= 5) {
                id = "ZombieVillager";
                out.put("Profession",new IntTag(type - 1));
            } else if (type == 6) id = "Husk";
        }
        if (crosses(from,to,7030) && id.equals("EntityHorse"))
            id = switch (integer(out.remove("Type"))) {
                case 1 -> "Donkey";
                case 2 -> "Mule";
                case 3 -> "ZombieHorse";
                case 4 -> "SkeletonHorse";
                default -> "Horse";
            };
        if (crosses(from,to,7050)) id = HistoricalEarlyTables.ENTITIES.getOrDefault(id,id);
        out.put("id",new StringTag(id));
        if (crosses(from,to,8081) && id.equals("minecraft:shulker")) out.putIfAbsent("Color",new ByteTag((byte)10));
    }

    static boolean readsBlock(Tag raw,int from) {
        if (!(raw instanceof CompoundTag record) || record.children().containsKey("calcite:unread")
                || !(record.children().get("id") instanceof StringTag name)) return false;
        return HistoricalFlattenedEntities.knownBlock(from < 704 ? name.value() : qualify(name.value()),from);
    }

    private static final Set<String> INVENTORIES = Set.of("minecraft:furnace","minecraft:chest",
            "minecraft:trapped_chest","minecraft:dispenser","minecraft:dropper","minecraft:brewing_stand",
            "minecraft:hopper","minecraft:shulker_box");

    static Tag block(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical block entity tree exceeds depth budget");
        if (!readsBlock(raw,from)) return raw;
        CompoundTag block = (CompoundTag)raw;
        String id = text(block.children().get("id"));
        if (from >= 704) id = qualify(id);
        String kind = HistoricalEarlyTables.BLOCKS.getOrDefault(id,id);
        var out = new LinkedHashMap<>(block.children());
        HistoricalLenientText.sign(out,from,to);
        if (INVENTORIES.contains(kind)) stacks(out,"Items",from,to,depth);
        if (kind.equals("minecraft:jukebox")) stack(out,"RecordItem",from,to,depth);
        if (id.equals("MobSpawner") || id.equals("minecraft:mob_spawner"))
            spawner(out,from,to,depth);
        if ((id.equals("FlowerPot") || id.equals("minecraft:flower_pot")) && out.get("Item") instanceof StringTag item) {
            String name = qualify(item.value());
            if (crosses(from,to,5020) && name.equals("minecraft:cooked_fished")) name = "minecraft:cooked_fish";
            if (crosses(from,to,8200) && name.equals("minecraft:totem")) name = "minecraft:totem_of_undying";
            out.put("Item",new StringTag(name));
        }
        if (crosses(from,to,7040)) id = HistoricalEarlyTables.BLOCKS.getOrDefault(id,id);
        out.put("id",new StringTag(id));
        if (crosses(from,to,8130) && id.equals("minecraft:shulker_box")) out.remove("Color");
        return update(block,out);
    }

    private static void spawner(Map<String,Tag> out,int from,int to,int depth) {
        if (to < 106) return;
        if (from < 106) {
            if (out.get("EntityId") instanceof StringTag name
                    && (!out.containsKey("SpawnData") || out.get("SpawnData") instanceof CompoundTag)) {
                var data = out.get("SpawnData") instanceof CompoundTag existing
                        ? new LinkedHashMap<>(existing.children()) : new LinkedHashMap<String,Tag>();
                data.put("id",new StringTag(name.value().isEmpty() ? "Pig" : name.value()));
                out.put("SpawnData",new CompoundTag(data));
                out.remove("EntityId");
            }
            var entries = ChunkSidecarNbt.elements(out.get("SpawnPotentials"));
            if (entries != null) out.put("SpawnPotentials",ChunkSidecarNbt.mixedList(entries.stream().map(v -> {
                if (!(v instanceof CompoundTag entry) || !(entry.children().get("Type") instanceof StringTag name)) return v;
                var fields = new LinkedHashMap<>(entry.children());
                var data = fields.remove("Properties") instanceof CompoundTag existing
                        ? new LinkedHashMap<>(existing.children()) : new LinkedHashMap<String,Tag>();
                data.put("id",name);
                fields.remove("Type");
                fields.put("Entity",new CompoundTag(data));
                return (Tag)new CompoundTag(fields);
            }).toList()));
            from = 106;
        }
        int origin = from;
        if (out.containsKey("SpawnData")) out.put("SpawnData",entity(out.get("SpawnData"),origin,to,depth + 1));
        if (out.get("SpawnPotentials") instanceof ListTag list && ChunkSidecarNbt.elements(list).stream()
                .allMatch(v -> v instanceof CompoundTag entry && readsEntity(entry.children().get("Entity"),origin))) {
            out.put("SpawnPotentials",mapList(list,v -> {
                var entry = (CompoundTag)v;
                var fields = new LinkedHashMap<>(entry.children());
                fields.put("Entity",entity(fields.get("Entity"),origin,to,depth + 1));
                return update(entry,fields);
            }));
        }
    }

    private static void stacks(Map<String,Tag> owner,String key,int from,int to,int depth) {
        if (owner.get(key) instanceof ListTag list
                && ChunkSidecarNbt.elements(list).stream().allMatch(v -> v instanceof CompoundTag))
            owner.put(key,mapList(list,v -> item(v,from,to,depth+1)));
    }

    private static void stack(Map<String,Tag> owner,String key,int from,int to,int depth) {
        if (owner.containsKey(key)) owner.put(key,item(owner.get(key),from,to,depth+1));
    }

    static Tag item(Tag raw,int from,int to) { return item(raw,from,to,0); }

    private static Tag item(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical item tree exceeds depth budget");
        if (from >= to || !(raw instanceof CompoundTag value) || !value.children().containsKey("id")) return raw;
        var out = new LinkedHashMap<>(value.children());
        Tag id = out.get("id");
        String name;
        if (id instanceof StringTag text) name = qualify(text.value());
        else if (crosses(from,to,1020) && number(id) != null) name = HistoricalLegacyItemFormat.earlyItemName(integer(id));
        else return raw;
        int entityFrom = from;
        if (id instanceof StringTag && out.get("tag") instanceof CompoundTag tag)
            out.put("tag", readItemTag(tag,name,from));
        if (crosses(from,to,1020) && name.equals("minecraft:potion") && out.get("tag") instanceof CompoundTag tag) {
            int damage = (short)integer(out.get("Damage"));
            var contents = new LinkedHashMap<>(tag.children());
            if (!(contents.get("Potion") instanceof StringTag)) {
                contents.put("Potion",new StringTag(HistoricalEarlyTables.potion(damage)));
                if ((damage & 16384) != 0) name = "minecraft:splash_potion";
                out.put("tag",new CompoundTag(contents));
            }
            if (damage != 0) out.put("Damage",new ShortTag((short)0));
        }
        if (crosses(from,to,1050) && name.equals("minecraft:spawn_egg")) {
            int damage = (short)integer(out.get("Damage"));
            String mob = HistoricalEarlyTables.eggEntity(damage);
            if (!mob.isEmpty()) {
                var tag = out.get("tag") instanceof CompoundTag c
                        ? new LinkedHashMap<>(c.children()) : new LinkedHashMap<String,Tag>();
                Tag old = tag.get("EntityTag");
                var fields = readsEntity(old,from)
                        ? new LinkedHashMap<>(((CompoundTag)old).children()) : new LinkedHashMap<String,Tag>();
                if (!mob.equals(text(fields.get("id")))) {
                    fields.put("id",new StringTag(mob));
                    tag.put("EntityTag",new CompoundTag(fields));
                    out.put("tag",new CompoundTag(tag));
                    entityFrom=105;
                }
            }
            if (damage != 0) out.put("Damage",new ShortTag((short)0));
        }
        HistoricalLenientText.book(out,name,from,to);
        if (crosses(from,to,8060) && Set.of("minecraft:potion","minecraft:splash_potion",
                "minecraft:lingering_potion","minecraft:tipped_arrow").contains(name)
                && (!out.containsKey("tag") || out.get("tag") instanceof CompoundTag)) {
            var tag = out.get("tag") instanceof CompoundTag compound
                    ? new LinkedHashMap<>(compound.children()) : new LinkedHashMap<String,Tag>();
            if (!(tag.get("Potion") instanceof StringTag)) tag.put("Potion",new StringTag("minecraft:water"));
            out.put("tag",new CompoundTag(tag));
        }
        if (crosses(from,to,5020) && name.equals("minecraft:cooked_fished")) name = "minecraft:cooked_fish";
        if (crosses(from,to,8200) && name.equals("minecraft:totem")) name = "minecraft:totem_of_undying";
        if (crosses(from,to,11250) && name.equals("minecraft:bed") && integer(out.get("Damage")) == 0)
            out.put("Damage",new ShortTag((short)14));
        if (name.equals("minecraft:shulker_box") && crosses(from,to,8130)
                && out.get("tag") instanceof CompoundTag t && t.children().get("BlockEntityTag") instanceof CompoundTag box) {
            var data = new LinkedHashMap<>(box.children());
            if (!data.containsKey(UNREAD_ITEM_BLOCK) && new StringTag("minecraft:shulker_box").equals(data.get("id"))
                    && HistoricalFlattenedEntities.knownBlock("minecraft:shulker_box",from) && data.containsKey("Color")) {
                String[] colors = {"white","orange","magenta","light_blue","yellow","lime","pink","gray","silver",
                        "cyan","purple","blue","brown","green","red","black"};
                int color = integer(data.remove("Color")) % colors.length;
                if (color < 0) throw new RecordFailure("legacy shulker color outside range");
                name = "minecraft:"+colors[color]+"_shulker_box";
                var fields = new LinkedHashMap<>(t.children());
                fields.put("BlockEntityTag",new CompoundTag(data));
                out.put("tag",new CompoundTag(fields));
            }
        }
        if (out.get("tag") instanceof CompoundTag tag) {
            var fields = new LinkedHashMap<>(tag.children());
            if (fields.containsKey("EntityTag"))
                fields.put("EntityTag",entity(fields.get("EntityTag"),entityFrom,to,depth+1));
            if (fields.get("BlockEntityTag") instanceof CompoundTag be && !be.children().containsKey(UNREAD_ITEM_BLOCK)) {
                Tag block = block(be,from,to,depth+1);
                if (block instanceof CompoundTag fixed && crosses(from,to,8040) && name.equals("minecraft:banner")
                        && new StringTag("minecraft:banner").equals(fixed.children().get("id"))
                        && number(fixed.children().get("Base")) != null) {
                    out.put("Damage",new ShortTag((short)(integer(fixed.children().get("Base")) & 15)));
                    if (!bannerPickMarker(fields.get("display"))) {
                        var contents = new LinkedHashMap<>(fixed.children());
                        contents.remove("Base");
                        block = new CompoundTag(contents);
                    }
                }
                fields.put("BlockEntityTag",block);
            }
            for (String list : List.of("Items","ChargedProjectiles")) stacks(fields,list,from,to,depth);
            out.put("tag",new CompoundTag(fields));
        }
        out.put("id",new StringTag(name));
        return update(value,out);
    }

    private static CompoundTag readItemTag(CompoundTag tag,String item,int from) {
        var fields = new LinkedHashMap<>(tag.children());
        if (fields.get("BlockEntityTag") instanceof CompoundTag block && !block.children().containsKey(UNREAD_ITEM_BLOCK)) {
            var data = new LinkedHashMap<>(block.children());
            String name = from < 704 ? HistoricalEarlyTables.ITEM_TO_TILE.get(item) : HistoricalEquipmentReread.itemToBlock(item);
            if (name != null) data.put("id",new StringTag(name));
            if (!(data.get("id") instanceof StringTag)) data.put(UNREAD_ITEM_BLOCK,new ByteTag((byte)1));
            fields.put("BlockEntityTag",new CompoundTag(data));
        }
        if (fields.get("EntityTag") instanceof CompoundTag entity && !entity.children().containsKey("id")) {
            String name = from < 705 ? HistoricalEarlyTables.ITEM_TO_ENTITY.get(item) : HistoricalComponentItems.itemEntityId(item);
            if (name != null && !name.isEmpty()) {
                var data = new LinkedHashMap<>(entity.children());
                data.put("id",new StringTag(name));
                fields.put("EntityTag",new CompoundTag(data));
            }
        }
        return update(tag,fields);
    }

    /** Reapply the item read hook when the player's schema writes and reads the item list again. */
    static Tag rereadPlayerItem(Tag raw,int schema,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical item tree exceeds depth budget");
        if (raw instanceof ListTag list) return mapList(list,v -> rereadPlayerItem(v,schema,depth + 1));
        if (!(raw instanceof CompoundTag record) || record.children().containsKey("calcite:unread")) return raw;
        var fields = new LinkedHashMap<>(record.children());
        if (fields.containsKey("Count") && fields.get("id") instanceof StringTag id && fields.get("tag") instanceof CompoundTag tag) {
            var body = new LinkedHashMap<>(tag.children());
            if (body.get("BlockEntityTag") instanceof CompoundTag block && !block.children().containsKey("id")) {
                var read = new LinkedHashMap<>(block.children());
                read.remove(UNREAD_ITEM_BLOCK);
                body.put("BlockEntityTag",new CompoundTag(read));
            }
            fields.put("tag",readItemTag(new CompoundTag(body),qualify(id.value()),schema));
        }
        fields.replaceAll((key,v) -> key.startsWith("calcite:") || key.equals("Equipment") || key.equals("Riding")
                || key.equals("Passengers") ? v : rereadPlayerItem(v,schema,depth + 1));
        return update(record,fields);
    }

    private static boolean bannerPickMarker(Tag raw) {
        return raw instanceof CompoundTag display && display.children().size() == 1
                && display.children().get("Lore") instanceof ListTag lore
                && ChunkSidecarNbt.elements(lore).equals(List.of(new StringTag("(+NBT")));
    }

    static Tag stripItemMarks(Tag raw) {
        if (raw instanceof CompoundTag c) {
            var fields = new LinkedHashMap<>(c.children());
            fields.remove(UNREAD_ITEM_BLOCK);
            fields.replaceAll((key,value) -> stripItemMarks(value));
            return update(c,fields);
        }
        return raw instanceof ListTag list ? mapList(list,HistoricalEarlyData::stripItemMarks) : raw;
    }

    private static void equipment(Map<String,Tag> m) {
        if (!(m.get("Equipment") instanceof ListTag list)) return;
        var items = ChunkSidecarNbt.elements(list);
        if (items.isEmpty() || !items.stream().allMatch(v -> v instanceof CompoundTag)) return;
        m.put("HandItems",new ListTag(10,List.of(items.getFirst(),EMPTY)));
        if (items.size() > 1) {
            var armor = new ArrayList<Tag>(4);
            for (int i = 1; i <= 4; i++) armor.add(i < items.size() ? items.get(i) : EMPTY);
            m.put("ArmorItems",new ListTag(10,armor));
        }
    }

    private static void facing(Map<String,Tag> out,boolean frame) {
        if (number(out.get("Facing")) != null) return;
        int direction;
        if (number(out.get("Direction")) != null) {
            direction = (byte)integer(out.remove("Direction")) % FACING.length;
            if (direction < 0) throw new RecordFailure("legacy block-facing direction outside range",
                    "java.lang.ArrayIndexOutOfBoundsException: Index "+direction+" out of bounds for length "+FACING.length);
            var step = FACING[direction];
            out.put("TileX",new IntTag(integer(out.get("TileX")) + step[0]));
            out.put("TileY",new IntTag(integer(out.get("TileY"))));
            out.put("TileZ",new IntTag(integer(out.get("TileZ")) + step[1]));
            if (frame && number(out.get("ItemRotation")) != null)
                out.put("ItemRotation",new ByteTag((byte)((byte)integer(out.get("ItemRotation")) * 2)));
        } else direction = (byte)integer(out.remove("Dir")) % FACING.length;
        out.put("Facing",new ByteTag((byte)direction));
    }

    private static FloatTag chance(List<Tag> list,int index) {
        return new FloatTag(index < list.size() ? floatValue(list.get(index)) : 0);
    }
    private static boolean zeroList(Tag raw,int count) {
        var values = ChunkSidecarNbt.elements(raw);
        return values != null && values.size() == count
                && values.stream().allMatch(v -> number(v) != null && floatValue(v) == 0);
    }
    private static Tag mapList(ListTag list,java.util.function.UnaryOperator<Tag> fix) {
        var elements = ChunkSidecarNbt.elements(list);
        var changed = elements.stream().map(fix).toList();
        return changed.equals(elements) ? list : ChunkSidecarNbt.mixedList(changed);
    }
    private static CompoundTag update(CompoundTag original,Map<String,Tag> fields) {
        return fields.equals(original.children()) ? original : new CompoundTag(fields);
    }
    private static boolean crosses(int from,int to,int key) { return from * 10 < key && to * 10 >= key; }
    private static String text(Tag raw) { return raw instanceof StringTag name ? name.value() : ""; }
    private static String qualify(String id) {
        return id.startsWith(":") ? "minecraft" + id : id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }
    private static Number number(Tag raw) { return ChunkSidecarNbt.number(raw); }
    private static int integer(Tag raw) { Number n = number(raw); return n == null ? 0 : n.intValue(); }
    private static boolean flag(Tag raw) { Number n = number(raw); return n != null && n.doubleValue() != 0; }
    private static float floatValue(Tag raw) {
        Number n = number(raw);
        float value = n == null ? 0 : n.floatValue();
        return value == 0 ? 0 : value;
    }
}
