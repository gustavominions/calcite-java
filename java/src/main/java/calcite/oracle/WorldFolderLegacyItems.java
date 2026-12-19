package calcite.oracle;

// Bounded legacy item schema stages from pinned MIT Calcite datafix/early.calx,
// datafix/fixes.calx, datafix/legacy_tables.calx and datafix/names.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;
import calcite.world.HistoricalEraPipeline;
import calcite.world.HistoricalItemAttributes;
import calcite.world.HistoricalItemTooltips;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static calcite.oracle.WorldFolderPlayers.*;

final class WorldFolderLegacyItems {
    private static final String M="minecraft:";
    private static final List<String> COLORS=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black");
    private static final List<String> PATTERNS=List.of(
            "b:base","bl:square_bottom_left","br:square_bottom_right","tl:square_top_left","tr:square_top_right",
            "bs:stripe_bottom","ts:stripe_top","ls:stripe_left","rs:stripe_right","cs:stripe_center",
            "ms:stripe_middle","drs:stripe_downright","dls:stripe_downleft","ss:small_stripes","cr:cross",
            "sc:straight_cross","bt:triangle_bottom","tt:triangle_top","bts:triangles_bottom","tts:triangles_top",
            "ld:diagonal_left","rd:diagonal_up_right","lud:diagonal_up_left","rud:diagonal_right","mc:circle",
            "mr:rhombus","vh:half_vertical","hh:half_horizontal","vhr:half_vertical_right","hhb:half_horizontal_bottom",
            "bo:border","cbo:curly_border","gra:gradient","gru:gradient_up","bri:bricks","glb:globe",
            "cre:creeper","sku:skull","flo:flower","moj:mojang","pig:piglin");
    private static final Map<Integer,String> ENCHANTMENTS=Map.ofEntries(
            Map.entry(0,"protection"),Map.entry(1,"fire_protection"),Map.entry(2,"feather_falling"),
            Map.entry(3,"blast_protection"),Map.entry(4,"projectile_protection"),Map.entry(5,"respiration"),
            Map.entry(6,"aqua_affinity"),Map.entry(7,"thorns"),Map.entry(8,"depth_strider"),Map.entry(9,"frost_walker"),
            Map.entry(10,"binding_curse"),Map.entry(16,"sharpness"),Map.entry(17,"smite"),Map.entry(18,"bane_of_arthropods"),
            Map.entry(19,"knockback"),Map.entry(20,"fire_aspect"),Map.entry(21,"looting"),Map.entry(22,"sweeping"),
            Map.entry(32,"efficiency"),Map.entry(33,"silk_touch"),Map.entry(34,"unbreaking"),Map.entry(35,"fortune"),
            Map.entry(48,"power"),Map.entry(49,"punch"),Map.entry(50,"flame"),Map.entry(51,"infinity"),
            Map.entry(61,"luck_of_the_sea"),Map.entry(62,"lure"),Map.entry(65,"loyalty"),Map.entry(66,"impaling"),
            Map.entry(67,"riptide"),Map.entry(68,"channeling"),Map.entry(70,"mending"),Map.entry(71,"vanishing_curse"));
    private static final Map<Integer,String> CLASSIC_EGGS=Map.ofEntries(
            Map.entry(50,"creeper"),Map.entry(51,"skeleton"),Map.entry(52,"spider"),Map.entry(54,"zombie"),
            Map.entry(55,"slime"),Map.entry(56,"ghast"),Map.entry(58,"enderman"),Map.entry(59,"cave_spider"),
            Map.entry(60,"silverfish"),Map.entry(61,"blaze"),Map.entry(62,"magma_cube"),Map.entry(65,"bat"),
            Map.entry(66,"witch"),Map.entry(67,"endermite"),Map.entry(68,"guardian"),Map.entry(69,"shulker"),
            Map.entry(90,"pig"),Map.entry(91,"sheep"),Map.entry(92,"cow"),Map.entry(93,"chicken"),
            Map.entry(94,"squid"),Map.entry(95,"wolf"),Map.entry(96,"mooshroom"),Map.entry(98,"ocelot"),
            Map.entry(100,"horse"),Map.entry(101,"rabbit"),Map.entry(120,"villager"));
    private static final Set<String> KNOWN_PLAIN=Set.of("stone","stick","firework_rocket","written_book","writable_book","enchanted_book",
            "chest","trapped_chest","shulker_box","banner","air");
    private static final Set<String> UNSUPPORTED_TAGS=Set.of("BlockStateTag","ChargedProjectiles","CustomModelData");
    private static final Set<String> NAMEABLE_BE=Set.of("banner","beacon","brewing_stand","chest","dispenser","dropper",
            "enchanting_table","furnace","hopper","shulker_box","trapped_chest");
    private static final Set<String> TYPED_PLAIN_TAGS=Set.of("BlockEntityTag","EntityTag","Items","ChargedProjectiles");
    private WorldFolderLegacyItems() {}

    @FunctionalInterface
    interface EntityFix {
        Tag upgrade(CompoundTag entity,int depth,int target);
    }

    /** The input hook emits its warnings before the first sequential datafix runs. */
    static void readWarnings(Map<String,Tag> player,List<String> warnings,int version,int original) {
        visitPlayer(player,warnings,version,original,false);
    }

    static void rereadNamesAt1458(Map<String,Tag> player,List<String> warnings,int original) {
        visitPlayer(player,warnings,1458,original,true);
    }

    static void readEggAt105(Map<String,Tag> player,List<String> warnings,int original) {
        for (String field:List.of("Inventory","EnderItems"))
            if (player.get(field) instanceof ListTag items && items.elements().stream().allMatch(CompoundTag.class::isInstance))
                for (Tag raw:items.elements()) inspectEggAt105((CompoundTag)raw,warnings,original,0);
    }

    private static void inspectEggAt105(CompoundTag item,List<String> warnings,int original,int depth) {
        if (depth>16) throw unsupported("legacy egg read traversal depth");
        if (!(item.children().get("tag") instanceof CompoundTag data)) return;
        if (item.children().get("id") instanceof StringTag id && whole(id.value()).equals(M+"spawn_egg")
                && data.children().get("EntityTag") instanceof CompoundTag entity
                && entity.children().get("id") instanceof StringTag old
                && HistoricalEraPipeline.readsEntity(entity,original)) {
            String replacement = CLASSIC_EGGS.get(value(item.children().get("Damage"),0)&255);
            if (replacement != null && !HistoricalEraPipeline.namespacedEarlyEntity(old.value()).equals(M+replacement))
                visitEntity(entity,warnings,105,original,depth+1,false);
        }
        for (String key:List.of("Items","ChargedProjectiles"))
            if (data.children().get(key) instanceof ListTag items && items.elements().stream().allMatch(CompoundTag.class::isInstance))
                for (Tag raw:items.elements()) inspectEggAt105((CompoundTag)raw,warnings,original,depth+1);
        if (data.children().get("BlockEntityTag") instanceof CompoundTag block
                && block.children().get("Items") instanceof ListTag items && items.elements().stream().allMatch(CompoundTag.class::isInstance))
            for (Tag raw:items.elements()) inspectEggAt105((CompoundTag)raw,warnings,original,depth+1);
    }

    private static void visitPlayer(Map<String,Tag> player,List<String> warnings,int version,int original,boolean namesOnly) {
        if (version>=135) {
            if (player.get("RootVehicle") instanceof CompoundTag vehicle)
                visitEntity(vehicle.children().get("Entity"),warnings,version,original,0,namesOnly);
            if (player.get("ender_pearls") instanceof ListTag pearls)
                for (Tag pearl:pearls.elements()) visitEntity(pearl,warnings,version,original,0,namesOnly);
        }
        for (String field:List.of("Inventory","EnderItems")) visitItems(player.get(field),warnings,version,original,0,namesOnly);
        if (version>=1022) for (String field:List.of("ShoulderEntityLeft","ShoulderEntityRight"))
            visitEntity(player.get(field),warnings,version,original,0,namesOnly);
    }

    private static void visitItems(Tag value,List<String> warnings,int version,int original,int depth,boolean namesOnly) {
        if (value instanceof ListTag list && list.elements().stream().allMatch(CompoundTag.class::isInstance))
            for (Tag raw:list.elements()) inspect((CompoundTag)raw,warnings,version,original,depth,namesOnly);
    }

    private static void visitEntity(Tag raw,List<String> warnings,int version,int original,int depth,boolean namesOnly) {
        if (depth>16) throw unsupported("legacy entity warning traversal depth");
        if (!(raw instanceof CompoundTag entity)) return;
        if (version>=705 && original<705 && entity.children().get("id") instanceof StringTag id)
            entity=new CompoundTag(with(entity.children(),"id",new StringTag(HistoricalEraPipeline.namespacedEarlyEntity(id.value()))));
        if (!HistoricalEraPipeline.readsEntity(entity,version)) return;
        var fields = entity.children();
        if (version<135) visitEntity(fields.get("Riding"),warnings,version,original,depth+1,namesOnly);
        else if (fields.get("Passengers") instanceof ListTag riders)
            for (Tag rider:riders.elements()) visitEntity(rider,warnings,version,original,depth+1,namesOnly);
        boolean filter = namesOnly && !new StringTag("").equals(fields.get("CustomName"));
        for (String field:version<100 ? List.of("Equipment") : List.of("ArmorItems","HandItems","Items"))
            visitItems(fields.get(field),warnings,version,original,depth+1,filter);
        if (fields.get("Item") instanceof CompoundTag stack) inspect(stack,warnings,version,original,depth+1,filter);
    }

    private static void inspect(CompoundTag stack,List<String> warnings,int version,int original,int depth,boolean namesOnly) {
        if(depth>16) throw unsupported("legacy warning traversal depth");
        if ((namesOnly || version!=original) && !stack.children().containsKey("Count")) return;
        if (!(stack.children().get("tag") instanceof CompoundTag tag)) return;
        Tag item = stack.children().get("id");
        String key = item instanceof StringTag name ? whole(name.value())
                : original < 102 && version >= 102 && numeric(item)
                ? HistoricalEraPipeline.numericItemName(value(item, 0)) : null;
        if (key == null) return;
        boolean resolved=Set.of(M+"chest",M+"trapped_chest",M+"banner").contains(key)
                || version>=704 && key.equals(M+"shulker_box")
                || version>=813 && shulkerItem(key);
        if (!namesOnly && tag.children().containsKey("BlockEntityTag") && !key.equals(M+"air") && !resolved)
            warnings.add("Unable to resolve BlockEntity for ItemStack: "+key);
        visitEntity(tag.children().get("EntityTag"),warnings,version,original,depth+1,namesOnly);
        if(tag.children().get("BlockEntityTag") instanceof CompoundTag e) {
            String kind = resolved ? key : e.children().get("id") instanceof StringTag id ? whole(id.value()) : "";
            boolean named = kind.startsWith(M) && (NAMEABLE_BE.contains(kind.substring(10)) || shulkerItem(kind));
            visitItems(e.children().get("Items"),warnings,version,original,depth+1,namesOnly && !named && !kind.isEmpty());
        }
        for (String field:List.of("Items","ChargedProjectiles"))
            visitItems(tag.children().get(field),warnings,version,original,depth+1,namesOnly);
    }

    // V99's read hook has already visited every item. The 108 UUID pass runs on typed
    // legacy entities before componentization can touch any stack, even an earlier one.
    static void readEntityUuidFields(Map<String,Tag> player) {
        for(String field:List.of("Inventory","EnderItems")) if(player.get(field) instanceof ListTag list)
            for(Tag value:list.elements()) {
                if(value instanceof CompoundTag slot && slot.children().get("id") instanceof StringTag id
                        && whole(id.value()).equals(M+"spawn_egg") && slot.children().get("tag") instanceof CompoundTag tag
                        && tag.children().get("EntityTag") instanceof CompoundTag entity
                        && entity.children().get("id") instanceof StringTag type
                        && CLASSIC_EGGS.containsValue(type.value().toLowerCase(java.util.Locale.ROOT))
                        && entity.children().get("UUID") instanceof StringTag uuid)
                    checkedUuid(uuid.value());
            }
    }
    private static UUID checkedUuid(String value) {
        try { return UUID.fromString(value); }
        catch(NumberFormatException bad) {
            // The datafix's historical substring parser names an empty group explicitly.
            if (bad.getMessage() == null || bad.getMessage().isEmpty())
                throw new OriginalFailure("java.lang.NumberFormatException: For input string: \"\" under radix 16");
            throw new OriginalFailure(bad.toString());
        }
        catch(IllegalArgumentException bad) { throw new OriginalFailure(bad.toString()); }
    }

    static Tag componentize(CompoundTag raw,int version,int depth,int target,EntityFix entities) {
        if(depth>16) throw unsupported("legacy item component depth");
        var fields=fresh(raw.children());
        Tag savedId = fields.get("id");
        String item = savedId instanceof StringTag id ? whole(id.value()) : version < 102 && numeric(savedId)
                ? HistoricalEraPipeline.numericItemName(value(savedId, 0)) : null;
        if (item == null) throw unsupported("missing pre-component item identity");
        if (!numeric(fields.get("Count"))) {
            if (fields.get("tag") instanceof CompoundTag data && data.children().keySet().equals(Set.of("BlockEntityTag"))
                    && !(data.children().get("BlockEntityTag") instanceof CompoundTag be && be.children().containsKey("id"))
                    && HistoricalEraPipeline.namedLegacyItem(item))
                return new CompoundTag(with(fields,"id",new StringTag(item)));
            throw unsupported("missing pre-component item count");
        }
        int rawCount=value(fields.get("Count"),1);
        var stack=new OldStack(fields.get("tag"));
        int hideFlags=value(stack.take("HideFlags"),0);
        if((hideFlags & ~(1|2|4|8|16|32|64|128))!=0) throw unsupported("unported historical item tooltip flags");
        int itemDamage=value(fields.get("Damage"),0);
        if(item.equals(M+"spawn_egg")) {
            String found=version<105?CLASSIC_EGGS.get(itemDamage&255):null;
            if(found!=null) {
                Tag previously=stack.tag.get("EntityTag");
                if(previously instanceof CompoundTag entity && entity.children().get("id") instanceof StringTag) {
                    var record=fresh(entity.children());
                    record.put("id",new StringTag(M+found));
                    stack.tag=with(stack.tag,"EntityTag",new CompoundTag(record));
                } else stack.tag=with(stack.tag,"EntityTag",new CompoundTag(Map.of("id",new StringTag(M+found))));
            }
            if(stack.take("EntityTag") instanceof CompoundTag entity && entity.children().get("id") instanceof StringTag e) {
                if (version<111 && target>=111 && (e.value().equals("Painting") || e.value().equals("ItemFrame"))) {
                    String failure=HistoricalEraPipeline.earlyHangingFailure(entity,version);
                    if (failure!=null) throw new OriginalFailure(failure);
                }
                var body=fresh(entity.children());
                String name=whole(HistoricalEraPipeline.namespacedEarlyEntity(e.value()).toLowerCase(java.util.Locale.ROOT));
                if(!name.startsWith(M) || !CLASSIC_EGGS.containsValue(name.substring(10)))
                    throw unsupported("older egg entity payload");
                if(version<108 && body.get("UUID") instanceof StringTag oldUuid) {
                    UUID parsed=checkedUuid(oldUuid.value());
                    long most=parsed.getMostSignificantBits(),least=parsed.getLeastSignificantBits();
                    body.remove("UUID");
                    if (most!=0 && least!=0) body.put("UUID",new IntArrayTag(new int[] {
                            (int)(most>>>32),(int)most,(int)(least>>>32),(int)least}));
                    else {
                        body.put("UUIDMost",new LongTag(most));
                        body.put("UUIDLeast",new LongTag(least));
                    }
                }
                item=name+"_spawn_egg";
                body.put("id",new StringTag(name));
                Tag data=new CompoundTag(body);
                if (body.keySet().stream().anyMatch(key -> !Set.of("id","UUID","UUIDMost","UUIDLeast").contains(key)))
                    data=entities.upgrade((CompoundTag)data,depth+1,target);
                stack.put("entity_data",data);
            } else throw unsupported("legacy egg item without a recognized entity type");
        } else {
            if(item.equals(M+"fireworks") && version<1452) item=M+"firework_rocket";
            boolean ordinary = TYPED_PLAIN_TAGS.containsAll(stack.tag.keySet());
            String flattened = ordinary ? HistoricalEraPipeline.flattenedItemName(item,itemDamage) : null;
            if ((!item.startsWith(M) || !KNOWN_PLAIN.contains(item.substring(10)) && !shulkerItem(item))
                    && !(ordinary && (item.equals(M) || flattened != null || HistoricalEraPipeline.namedLegacyItem(item))))
                throw unsupported("legacy item name "+item);
            if(itemDamage!=0) {
                if (!ordinary || version>=1452 || target<1452 || flattened==null) throw unsupported("legacy nonzero base item damage");
                item=flattened;
            }
            numberComponent(stack,"Damage","damage");
            numberComponent(stack,"RepairCost","repair_cost");
            if(stack.tag.containsKey("EntityTag")) {
                Tag entity=stack.take("EntityTag");
                if (entity instanceof CompoundTag typed) {
                    if (version<705 && typed.children().get("id") instanceof StringTag id)
                        typed=new CompoundTag(with(typed.children(),"id",new StringTag(HistoricalEraPipeline.namespacedEarlyEntity(id.value()))));
                    entity=entities.upgrade(typed,depth+1,target);
                }
                stack.put("entity_data",entity);
            }
            // These typed lists stop receiving item fixes when the enclosing stack moves the
            // legacy tag to custom_data at componentization.
            for (String key:List.of("Items","ChargedProjectiles")) {
                if (!(stack.tag.get(key) instanceof ListTag list) || !list.elements().stream().allMatch(CompoundTag.class::isInstance)) continue;
                var fixed=new ArrayList<Tag>();
                for (Tag nested:list.elements()) {
                    var compound=(CompoundTag)nested;
                    fixed.add(compound.children().isEmpty() ? compound : componentize(compound,version,depth+1,Math.min(target,3819),entities));
                }
                stack.tag=with(stack.tag,key,tags(fixed));
            }
            if(stack.tag.containsKey("BlockEntityTag"))
                item=block(stack,item,version,depth,target,entities);
            if(item.equals(M+"written_book")||item.equals(M+"writable_book")) book(stack,item,version);
            if(item.equals(M+"firework_rocket")) fireworks(stack);
        }
        display(stack,version,(hideFlags & 64)!=0);
        if(version<1494 && stack.tag.get("ench") instanceof ListTag ench) {
            stack.take("ench");
            stack.tag=with(stack.tag,"Enchantments",numericEnchantments(ench));
        }
        if(version<1494 && stack.tag.get("StoredEnchantments") instanceof ListTag stored)
            stack.tag=with(stack.tag,"StoredEnchantments",numericEnchantments(stored));
        enchantments(stack,"Enchantments","enchantments",version,(hideFlags & 1)!=0);
        if(item.equals(M+"enchanted_book"))
            enchantments(stack,"StoredEnchantments","stored_enchantments",version,(hideFlags & 32)!=0);
        if(value(stack.take("Unbreakable"),0)!=0)
            stack.put("unbreakable",(hideFlags & 4)!=0 ? new CompoundTag(Map.of("show_in_tooltip",new ByteTag((byte)0)))
                    : new CompoundTag(Map.of()));
        Tag trim=stack.take("Trim");
        if(trim instanceof CompoundTag c && (hideFlags & 128)!=0)
            trim=new CompoundTag(with(c.children(),"show_in_tooltip",new ByteTag((byte)0)));
        if(trim!=null) stack.put("trim",trim);
        if((hideFlags & 32)!=0) stack.put("hide_additional_tooltip",new CompoundTag(Map.of()));
        Tag canDestroy=stack.take("CanDestroy"), canPlace=stack.take("CanPlaceOn");
        if((canDestroy!=null || canPlace!=null) && stack.tag.containsKey("calcite:untyped_names"))
            throw unsupported("reserved legacy block-name marker");
        if(canDestroy!=null) stack.put("can_break",LegacyItemPredicates.component(canDestroy,version,(hideFlags & 8)!=0));
        if(canPlace!=null) stack.put("can_place_on",LegacyItemPredicates.component(canPlace,version,(hideFlags & 16)!=0));
        Tag attributes=stack.take("AttributeModifiers");
        if(attributes!=null) {
            for(var entry:HistoricalItemAttributes.legacy(attributes,version,(hideFlags & 2)!=0,
                    target).entrySet())
                stack.components=with(stack.components,entry.getKey(),entry.getValue());
        }
        stack.components=fresh(HistoricalItemTooltips.upgrade(stack.components,3818,target));
        if(stack.tag.keySet().stream().anyMatch(UNSUPPORTED_TAGS::contains))
            throw unsupported("unported historical item tag");
        if(stack.odd!=null) stack.put("custom_data",stack.odd);
        else if(!stack.tag.isEmpty()) stack.put("custom_data",new CompoundTag(stack.tag));
        fields=with(fields,"id",null);fields=with(fields,"Count",null);fields=with(fields,"tag",null);
        if(raw.children().containsKey("Damage")) fields=with(fields,"Damage",null);
        var write=new HashMap<String,Tag>();
        write=with(write,"id",new StringTag(item));
        write=with(write,"count",new IntTag(rawCount));
        if(!stack.components.isEmpty()) write=with(write,"components",new CompoundTag(stack.components));
        fields=copy(fields);fields.putAll(write);
        return new CompoundTag(copy(fields));
    }

    private static boolean shulkerItem(String id) {
        if(id.equals(M+"shulker_box") || id.equals(M+"silver_shulker_box")) return true;
        return COLORS.stream().anyMatch(color -> id.equals(M+color+"_shulker_box"));
    }

    /** 1458 re-reads an entity with an empty name and visits its typed legacy block-entity items. */
    static boolean holdsNameableBlockEntity(Tag tag,int depth) {
        if (depth>16) throw unsupported("legacy nameable block entity tree depth");
        if (tag instanceof ListTag list) {
            for (Tag element:list.elements()) if(holdsNameableBlockEntity(element,depth+1)) return true;
        } else if (tag instanceof CompoundTag map) {
            var fields=map.children();
            if (fields.containsKey("calcite:unread")) return false;
            if (fields.get("id") instanceof StringTag item && fields.containsKey("Count")
                    && fields.get("tag") instanceof CompoundTag data
                    && data.children().get("BlockEntityTag") instanceof CompoundTag block) {
                String kind=block.children().get("id") instanceof StringTag id ? whole(id.value()) : whole(item.value());
                if (shulkerItem(kind)) kind=M+"shulker_box";
                if (kind.startsWith(M) && NAMEABLE_BE.contains(kind.substring(M.length()))) return true;
            }
            for (var e:fields.entrySet())
                if (!e.getKey().startsWith("calcite:") && holdsNameableBlockEntity(e.getValue(),depth+1)) return true;
        }
        return false;
    }

    private static String block(OldStack stack,String item,int version,int depth,int target,EntityFix entities) {
        if(!(stack.tag.get("BlockEntityTag") instanceof CompoundTag map)) {
            stack.put("block_entity_data",stack.take("BlockEntityTag"));
            return item;
        }
        var e=fresh(map.children());
        if (version < 813 && item.equals(M+"shulker_box") && e.containsKey("Color")) {
            boolean typed = e.get("id") instanceof StringTag id && whole(id.value()).equals(M+"shulker_box");
            if (typed || version >= 704) {
                int index = value(e.remove("Color"),0) % 16;
                if (index < 0) throw new OriginalFailure(
                        "java.lang.ArrayIndexOutOfBoundsException: Index "+index+" out of bounds for length 16");
                item = M+(index==8?"silver":color(index))+"_shulker_box";
            }
        }
        if(item.equals(M+"banner")) {
            int base=value(e.remove("Base"),0);
            int dye=version<1452?15-(base&15):base;
            item=M+color(dye)+"_banner";
            if(e.remove("Patterns") instanceof ListTag list) {
                var patterns=new ArrayList<Tag>();
                for(Tag raw:list.elements()) {
                    if(!(raw instanceof CompoundTag line)) throw unsupported("legacy banner pattern");
                    var pattern=fresh(line.children());
                    if(pattern.get("Pattern") instanceof StringTag code) {
                        pattern=with(pattern,"Pattern",null);
                        pattern=with(pattern,"pattern",new StringTag(pattern(code.value())));
                    }
                    int old=value(pattern.get("Color"),0);
                    pattern=with(pattern,"color",new StringTag(color(version<1452?15-(old&15):old)));
                    pattern=with(pattern,"Color",null);
                    patterns.add(new CompoundTag(pattern));
                }
                stack.put("banner_patterns",tags(patterns));
            }
        } else if(item.equals(M+"chest") || item.equals(M+"trapped_chest") || shulkerItem(item)) {
            if(e.remove("Items") instanceof ListTag list) {
                var kept=new ArrayList<Tag>();
                for(Tag raw:list.elements()) {
                    if(!(raw instanceof CompoundTag prior)) throw unsupported("legacy nested item shape");
                    var itemFields=fresh(prior.children());
                    int slot=value(itemFields.remove("Slot"),0)&255;
                    Tag nested=componentize(new CompoundTag(itemFields),version,depth+1,target,entities);
                    var slotted=new HashMap<String,Tag>();slotted.put("slot",new IntTag(slot));slotted.put("item",nested);
                    kept.add(new CompoundTag(slotted));
                }
                if(!kept.isEmpty()) stack.put("container",tags(kept));
            }
            if(e.remove("Lock") instanceof StringTag lock && !lock.value().isEmpty()) {
                String escaped=lock.value().replace("\\","\\\\").replace("\"","\\\"");
                stack.put("lock",new CompoundTag(Map.of("components",
                        new CompoundTag(Map.of(M+"custom_name",new StringTag("\""+escaped+"\""))))));
            }
            if(e.get("CustomName") instanceof StringTag name) e.put("CustomName",text(name,version<1458));
            if(e.keySet().stream().anyMatch(k -> Set.of("LootTable","LootTableSeed").contains(k)))
                throw unsupported("legacy item container loot");
            e.put("id",new StringTag(item.equals(M+"trapped_chest")?M+"chest"
                    :shulkerItem(item)?M+"shulker_box":item));
            if(e.size()>1) stack.put("block_entity_data",new CompoundTag(e));
        } else {
            if (e.containsKey("id") || e.containsKey("Lock") || e.containsKey("LootTable"))
                throw unsupported("legacy item block entity type "+item);
            if (!e.isEmpty()) stack.put("block_entity_data",new CompoundTag(e));
        }
        stack.take("BlockEntityTag");
        return item.equals(M+"silver_shulker_box") ? M+"light_gray_shulker_box" : item;
    }


    private static ListTag numericEnchantments(ListTag list) {
        var out=new ArrayList<Tag>();
        for(Tag raw:list.elements()) {
            if(raw instanceof CompoundTag entry) {
                var fields=fresh(entry.children());
                String key=ENCHANTMENTS.get(value(fields.get("id"),0));
                fields=with(fields,"id",new StringTag(key==null?"null":M+key));
                raw=new CompoundTag(fields);
            }
            out.add(raw);
        }
        return tags(out);
    }

    private static void enchantments(OldStack stack,String key,String component,int version,boolean hidden) {
        Tag raw=stack.take(key);
        var levels=new HashMap<String,Tag>();
        if(raw instanceof ListTag list) for(Tag entry:list.elements()) {
            if(!(entry instanceof CompoundTag e) || !(e.children().get("id") instanceof StringTag id)
                    || !numeric(e.children().get("lvl"))) continue;
            int level=Math.clamp(value(e.children().get("lvl"),0),0,255);
            String name=id.value();
            if(version<3803 && (name.equals("minecraft:sweeping") || name.equals("sweeping")))
                name="minecraft:sweeping_edge";
            if(level>0) levels.put(name,new IntTag(level));
        }
        if(!levels.isEmpty() || hidden) {
            var fields=new HashMap<String,Tag>();
            fields.put("levels",new CompoundTag(levels));
            if(hidden) fields.put("show_in_tooltip",new ByteTag((byte)0));
            stack.put(component,new CompoundTag(fields));
        }
        if(raw!=null && levels.isEmpty()) stack.put("enchantment_glint_override",new ByteTag((byte)1));
    }

    private static boolean numeric(Tag tag) {
        return tag instanceof ByteTag || tag instanceof ShortTag || tag instanceof IntTag || tag instanceof LongTag
                || tag instanceof FloatTag || tag instanceof DoubleTag;
    }

    private static void display(OldStack stack,int version,boolean hideDye) {
        Tag raw=stack.tag.get("display");
        if(raw==null) {
            if(hideDye) stack.put("dyed_color",new CompoundTag(Map.of("rgb",new IntTag(10511680),
                    "show_in_tooltip",new ByteTag((byte)0))));
            return;
        }
        if(!(raw instanceof CompoundTag map)) throw unsupported("legacy display is not a map");
        var fields=fresh(map.children());
        if(fields.get("Name") instanceof StringTag name) {
            stack.put("custom_name",text(name,version<1458));fields=with(fields,"Name",null);
        }
        if(fields.get("Lore") instanceof ListTag lore) {
            var lines=new ArrayList<Tag>();
            for(Tag line:lore.elements()) {
                if(!(line instanceof StringTag t)) throw unsupported("legacy display lore shape");
                lines.add(text(t,version<1458));
            }
            stack.put("lore",tags(lines)); fields=with(fields,"Lore",null);
        }
        if(numeric(fields.get("color")) || hideDye) {
            var dye=new HashMap<String,Tag>();
            dye.put("rgb",new IntTag(value(fields.get("color"),10511680)));
            if(hideDye) dye.put("show_in_tooltip",new ByteTag((byte)0));
            stack.put("dyed_color",new CompoundTag(dye));
        }
        fields=with(fields,"color",null);
        stack.tag=with(stack.tag,"display",fields.isEmpty()?null:new CompoundTag(fields));
    }

    private static void book(OldStack stack,String item,int version) {
        Tag pages=stack.take("pages");
        var body=new HashMap<String,Tag>();
        if(item.equals(M+"written_book")) {
            var title=stack.take("title");
            body.put("title",new CompoundTag(Map.of("raw",title instanceof StringTag?title:new StringTag(""))));
            for(String key:List.of("author","resolved","generation")) {
                Tag tag=stack.take(key);
                if(tag!=null) body=with(body,key,tag);
            }
        }
        if(pages instanceof ListTag list) {
            var values=new ArrayList<Tag>();
            for(Tag raw:list.elements()) {
                if(!(raw instanceof StringTag page)) throw unsupported("legacy page shape");
                Tag pageText=item.equals(M+"written_book")?text(page,version<165):page;
                values.add(new CompoundTag(Map.of("raw",pageText)));
            }
            body.put("pages",tags(values));
        } else if(pages!=null) throw unsupported("legacy pages list");
        if(stack.tag.containsKey("filtered_pages")||stack.tag.containsKey("filtered_title"))
            throw unsupported("legacy filtered book content");
        if(!body.isEmpty()) stack.put(item.equals(M+"written_book")?"written_book_content":"writable_book_content",new CompoundTag(body));
    }

    private static void fireworks(OldStack stack) {
        Tag raw=stack.tag.get("Fireworks");
        if(raw==null) return;
        if(!(raw instanceof CompoundTag firework)) throw unsupported("legacy firework record");
        var left=fresh(firework.children());
        var converted=new HashMap<String,Tag>();
        var explosions=new ArrayList<Tag>();
        if(left.get("Explosions") instanceof ListTag list) for(Tag t:list.elements()) {
            if(!(t instanceof CompoundTag map)) throw unsupported("legacy firework explosion");
            var e=fresh(map.children());
            var shapes=List.of("small_ball","large_ball","star","creeper","burst");
            int type=value(e.get("Type"),0);
            e.put("shape",new StringTag(shapes.get(type<0||type>=shapes.size()?0:type)));
            e.remove("Type");
            for(String[] key:new String[][]{{"Colors","colors"},{"FadeColors","fade_colors"},{"Trail","has_trail"},{"Flicker","has_twinkle"}})
                if(e.containsKey(key[0])) e.put(key[1],e.remove(key[0]));
            explosions.add(new CompoundTag(e));
        }
        left=with(left,"Explosions",null);
        int time=value(left.get("Flight"),0);
        left=with(left,"Flight",null);
        converted.put("explosions",tags(explosions));
        converted.put("flight_duration",new ByteTag((byte)time));
        stack.put("fireworks",new CompoundTag(converted));
        stack.tag=with(stack.tag,"Fireworks",left.isEmpty()?null:new CompoundTag(left));
    }

    private static void numberComponent(OldStack stack,String name,String component) {
        Tag value=stack.take(name);
        int n=value(value,0);
        if(n!=0) stack.put(component,new IntTag(n));
    }
    private static Tag text(StringTag raw,boolean primitive) {
        if(primitive) return new CompoundTag(Map.of("text",raw));
        Object parsed;
        try { parsed=JsonReader.parseDocument(raw.value()); }
        catch(IllegalArgumentException invalid) { return new CompoundTag(Map.of("text",raw)); }
        if(parsed instanceof String s) return new StringTag(s);
        if(parsed instanceof Map<?,?> m && m.size()==1 && m.get("text") instanceof String s)
            return new CompoundTag(Map.of("text",new StringTag(s)));
        throw unsupported("legacy styled text");
    }
    private static int value(Tag value,int fallback) { return WorldFolderOracle.rawInt(value,fallback); }
    private static String whole(String key) { return key.contains(":")?key:M+key; }
    private static String color(int index) { return index<0||index>=16?"white":COLORS.get(index); }
    private static String pattern(String raw) {
        for(String entry:PATTERNS) if(entry.startsWith(raw+":")) return M+entry.substring(raw.length()+1);
        return raw;
    }
    private static ListTag tags(List<Tag> list) {
        if(list.isEmpty()) return new ListTag(0,List.of());
        if(list.stream().anyMatch(v -> v.type()!=list.getFirst().type()))
            throw unsupported("legacy mixed-type item list");
        return new ListTag(list.getFirst().type(),list);
    }
    private static UnsupportedOperationException unsupported(String reason) { return new UnsupportedOperationException(reason); }
    private static final class OldStack {
        HashMap<String,Tag> tag;
        HashMap<String,Tag> components=new HashMap<>();
        final Tag odd;
        OldStack(Tag raw) {
            if(raw instanceof CompoundTag c) { tag=fresh(c.children());odd=null; }
            else { tag=new HashMap<>();odd=raw; }
        }
        Tag take(String key) { Tag value=tag.get(key);tag=with(tag,key,null);return value; }
        void put(String key,Tag value) { components=with(components,M+key,value); }
    }
}
