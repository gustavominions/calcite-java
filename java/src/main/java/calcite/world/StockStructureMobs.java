package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Finalization of supported living entities in jigsaw templates. */
final class StockStructureMobs {
    private static final String BONUS="minecraft:random_spawn_bonus";
    private StockStructureMobs() {}

    static boolean supports(String id) {
        return switch(id) {
            case "minecraft:villager","minecraft:iron_golem","minecraft:shulker","minecraft:evoker",
                 "minecraft:vindicator","minecraft:allay","minecraft:elder_guardian","minecraft:drowned",
                 "minecraft:piglin","minecraft:hoglin","minecraft:piglin_brute","minecraft:cat",
                 "minecraft:cow","minecraft:horse","minecraft:pig","minecraft:sheep","minecraft:camel",
                 "minecraft:zombie_villager" -> true;
            default -> false;
        };
    }

    /** Complete a placed template mob and return its decoration-seeded UUID. */
    static UUID finish(String id,Map<String,Tag> tags,FeatureRegion region,double x,double y,double z) {
        if(!supports(id)) throw new UnsupportedOperationException("structure mob: "+id);
        int type=switch(id) {
            case "minecraft:villager"->145;case "minecraft:iron_golem"->73;case "minecraft:shulker"->117;
            case "minecraft:evoker"->47;case "minecraft:vindicator"->146;case "minecraft:allay"->2;
            case "minecraft:elder_guardian"->41;case "minecraft:drowned"->39;
            case "minecraft:piglin"->104;case "minecraft:hoglin"->66;case "minecraft:piglin_brute"->105;
            case "minecraft:cat"->21;case "minecraft:cow"->30;case "minecraft:horse"->68;
            case "minecraft:pig"->103;case "minecraft:sheep"->116;case "minecraft:camel"->19;
            case "minecraft:zombie_villager"->159;
            default->throw new UnsupportedOperationException("structure mob: "+id);
        };
        var at=new FeatureRegion.Pos((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z));
        long packed=((long)at.x()&0x3ffffffL)<<38|((long)at.z()&0x3ffffffL)<<12|((long)at.y()&0xfffL);
        int ordinal=region.nextStructureMobOrdinal(packed,type);
        long seed=mix(mix(region.seed()^packed)+((long)ordinal<<32|Integer.toUnsignedLong(type)));
        var entityRandom=WorldgenRandom.legacy(seed);
        long most=(entityRandom.nextLong()&~0xf000L)|0x4000L;
        long least=(entityRandom.nextLong()&0x3fffffffffffffffL)|Long.MIN_VALUE;
        // The decoration's shared random is not currently passed through the template placer.
        // Use a separate position-derived stream for finalization until it is available.
        var finalizeRandom=WorldgenRandom.legacy(mix(seed^0x6a09e667f3bcc909L));
        attributes(id,tags,finalizeRandom);
        tags.put("LeftHanded",flag(finalizeRandom.nextFloat()<0.05f));
        tags.putIfAbsent("CanPickUpLoot",flag(false));
        tags.putIfAbsent("PersistenceRequired",flag(false));
        tags.putIfAbsent("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        tags.putIfAbsent("fall_distance",new DoubleTag(0));
        tags.putIfAbsent("Fire",new ShortTag((short)-1));
        tags.putIfAbsent("Air",new ShortTag((short)300));
        tags.putIfAbsent("OnGround",flag(false));
        tags.putIfAbsent("Invulnerable",flag(false));
        tags.putIfAbsent("PortalCooldown",new IntTag(0));
        tags.putIfAbsent("HurtTime",new ShortTag((short)0));
        tags.putIfAbsent("DeathTime",new ShortTag((short)0));
        tags.putIfAbsent("AbsorptionAmount",new FloatTag(0));
        tags.putIfAbsent("current_impulse_context_reset_grace_time",new IntTag(0));
        tags.putIfAbsent("FallFlying",flag(false));
        tags.putIfAbsent("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of()))));
        if(id.equals("minecraft:villager")) {
            tags.putIfAbsent("Health",new FloatTag(20));
            tags.putIfAbsent("Age",new IntTag(0));
            tags.putIfAbsent("ForcedAge",new IntTag(0));
            tags.putIfAbsent("AgeLocked",flag(false));
            Tag data=tags.get("VillagerData");
            if(data!=null&&!(data instanceof CompoundTag))
                throw new UnsupportedOperationException("invalid template VillagerData");
            if(data==null) {
                String kind=villagerType(region.biome(at));
                tags.put("VillagerData",new CompoundTag(Map.of("type",new StringTag("minecraft:"+kind),
                        "profession",new StringTag("minecraft:none"),"level",new IntTag(1))));
            }
            tags.put("VillagerDataFinalized",flag(true));
            tags.putIfAbsent("Inventory",new ListTag(0,List.of()));
            tags.putIfAbsent("Gossips",new ListTag(0,List.of()));
            tags.putIfAbsent("FoodLevel",new ByteTag((byte)0));
            tags.putIfAbsent("Xp",new IntTag(0));
            tags.putIfAbsent("LastRestock",new LongTag(0));
            tags.putIfAbsent("LastGossipDecay",new LongTag(0));
            tags.putIfAbsent("RestocksToday",new IntTag(0));
        } else if(id.equals("minecraft:iron_golem")) {
            tags.putIfAbsent("Health",new FloatTag(100));
            tags.putIfAbsent("PlayerCreated",flag(false));
            tags.putIfAbsent("anger_end_time",new LongTag(-1));
        } else {
            double health=20;
            for(var base:StockStructureMobAttributes.forType(id))
                if(base.id().equals("minecraft:max_health"))health=base.value();
            tags.putIfAbsent("Health",new FloatTag((float)health));
        }
        return new UUID(most,least);
    }

    static HashMap<String,Tag> freshEntity(String id,double x,double y,double z,float yaw) {
        var tags=new HashMap<String,Tag>();
        tags.put("id",new StringTag(id));
        tags.put("Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z))));
        tags.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(0))));
        tags.put("fall_distance",new DoubleTag(0));
        tags.put("Fire",new ShortTag((short)0));
        tags.put("Air",new ShortTag((short)300));
        tags.put("OnGround",flag(false));
        tags.put("Invulnerable",flag(false));
        tags.put("PortalCooldown",new IntTag(0));
        tags.put("UUID",new IntArrayTag(new int[4]));
        return tags;
    }

    static void spawnEndCitySentry(FeatureRegion region,FeatureRegion.Pos at) {
        // End City sentries are constructed, not finalized.
        var tags=freshMob(region,at,"minecraft:shulker",117,30,new ListTag(0,List.of()),false,false);
        tags.put("AttachFace",new ByteTag((byte)0));
        tags.put("Peek",new ByteTag((byte)0));
        tags.put("Color",new ByteTag((byte)16));
        region.addEntity(at,new CompoundTag(tags));
    }

    /** Fresh, persistent mobs made by the detached mansion DATA markers.
     * The Level random here is the generation region's stream, not the piece's.
     * Only changed native attributes are serialized, unlike a loaded template. */
    static void spawnMansionMarker(FeatureRegion region,FeatureRegion.Pos at,String id) {
        int type=switch(id){
            case "minecraft:vindicator" -> 146;
            case "minecraft:evoker" -> 47;
            case "minecraft:allay" -> 2;
            default -> throw new IllegalArgumentException("unsupported stock mansion marker: "+id);
        };
        var random=region.regionRandom();
        var tags=freshFinalizedStructureMob(region,at,id,type,type==2?20:24,type==2?16:12,random);
        if(type==2){
            tags.put("Inventory",new ListTag(0,List.of()));
            tags.put("listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),
                    "event_delay",new IntTag(0))));
            tags.put("DuplicationCooldown",new LongTag(0));
        }else{
            tags.put("PatrolLeader",flag(false));tags.put("Patrolling",flag(false));
            tags.put("Wave",new IntTag(0));tags.put("CanJoinRaid",flag(true));
            if(type==47)tags.put("SpellTicks",new IntTag(0));
            if(type==146){
                // Native fresh generation has special difficulty zero, but
                // Vindicator.enchant_equipment still draws for its iron axe.
                random.nextFloat();
                tags.put("equipment",new CompoundTag(Map.of("mainhand",stockEquipment("iron_axe"))));
            }
        }
        region.addEntity(at,new CompoundTag(tags));
    }

    /** The monument's existing three fresh elder encounters in the private
     * normal generation cohort, not a new live guardian admission. */
    static void spawnMonumentElder(FeatureRegion region,FeatureRegion.Pos at) {
        var tags=freshFinalizedStructureMob(region,at,"minecraft:elder_guardian",41,80,16,region.regionRandom());
        region.addEntity(at,new CompoundTag(tags));
    }

    // Native Mob.finalizeSpawn for a fresh structure mob: only the instantiated
    // follow range is saved, with the actual level random's bonus and handedness.
    private static HashMap<String,Tag> freshFinalizedStructureMob(FeatureRegion region,FeatureRegion.Pos at,
            String id,int type,float health,double follow,WorldgenRandomBits random) {
        var bonus=savedModifier(BONUS,random.triangle(0,0.11485000000000001),"add_multiplied_base");
        boolean left=random.nextFloat()<.05f;
        return freshMob(region,at,id,type,health,
                new ListTag(10,List.of(savedAttribute("minecraft:follow_range",follow,List.of(bonus)))),true,left);
    }

    static void spawnSwampHutMob(FeatureRegion region,FeatureRegion.Pos at,boolean cat) {
        var random=region.regionRandom();
        double bonus=random.triangle(0,0.11485000000000001);
        boolean left=random.nextFloat()<.05f;
        var modifier=new HashMap<String,Tag>();
        modifier.put("id",new StringTag(BONUS));
        modifier.put("amount",new DoubleTag(bonus));
        modifier.put("operation",new StringTag("add_multiplied_base"));
        var follow=new HashMap<String,Tag>();
        follow.put("id",new StringTag("minecraft:follow_range"));
        follow.put("base",new DoubleTag(16));
        follow.put("modifiers",new ListTag(10,List.of(new CompoundTag(modifier))));
        var attributes=new ListTag(10,List.of(new CompoundTag(follow)));
        var tags=cat?freshMob(region,at,"minecraft:cat",21,10,attributes,true,left)
                :freshMob(region,at,"minecraft:witch",150,26,attributes,true,left);
        if(cat) {
            // The hut selects all_black at a higher priority than every other variant.
            random.nextInt(1);
            String sound=random.nextInt(2)==0?"minecraft:classic":"minecraft:royal";
            tags.put("Age",new IntTag(0));
            tags.put("ForcedAge",new IntTag(0));
            tags.put("AgeLocked",flag(false));
            tags.put("InLove",new IntTag(0));
            tags.put("Sitting",flag(false));
            tags.put("CollarColor",new ByteTag((byte)14));
            tags.put("variant",new StringTag("minecraft:all_black"));
            tags.put("sound_variant",new StringTag(sound));
        } else {
            tags.put("PatrolLeader",flag(false));
            tags.put("Patrolling",flag(false));
            tags.put("Wave",new IntTag(0));
            tags.put("CanJoinRaid",flag(true));
        }
        region.addEntity(at,new CompoundTag(tags));
    }

    // Fixed stock family, not an arbitrarily authored zombie villager NBT loader.
    static boolean villageZombieTemplate(String name) {
        if(!name.startsWith("minecraft:village/")||!name.contains("/zombie/villagers/"))return false;
        String[] parts=name.split("/");
        return parts.length==5&&parts[0].equals("minecraft:village")
                &&List.of("desert","plains","savanna","snowy","taiga").contains(parts[1])
                &&parts[2].equals("zombie")&&parts[3].equals("villagers")
                &&List.of("nitwit","unemployed").contains(parts[4]);
    }

    private static boolean emptyStockList(Tag value,int size){
        return value instanceof ListTag list&&list.elements().size()==size
                &&list.elements().stream().allMatch(t->t instanceof CompoundTag c&&c.children().isEmpty());
    }

    /** Native Mob.loaded + placed + zombie finalize for the ten authored abandoned
     * village jigsaw anchors. Detached normal generation, no live owner. */
    static boolean placeVillageZombie(FeatureRegion region,FeatureRegion.Pos at,String id,Map<String,Tag> source,
                                     double x,double y,double z,float yaw,float pitch,String template){
        if(!id.equals("minecraft:zombie_villager")||!villageZombieTemplate(template)
                ||!new StringTag(id).equals(source.get("id"))
                ||!source.keySet().equals(java.util.Set.of(
                "HurtByTimestamp","FallFlying","ForcedAge","Gossips","Invulnerable","AbsorptionAmount",
                "PortalCooldown","DeathTime","Xp","PersistenceRequired","id","UUID","food_level","Age","Motion",
                "Leashed","Health","LeftHanded","Air","Dimension","OnGround","fall_distance","Rotation",
                "HandItems","Pos","lastRestock","ArmorItems","Fire","CanPickUpLoot","VillagerData","attributes",
                "HurtTime","Inventory"))||!emptyStockList(source.get("Gossips"),0)
                ||!emptyStockList(source.get("Inventory"),0)||!emptyStockList(source.get("attributes"),0)
                ||!emptyStockList(source.get("HandItems"),2)||!emptyStockList(source.get("ArmorItems"),4)
                ||!(source.get("VillagerData") instanceof CompoundTag data)
                ||!(source.get("Motion") instanceof ListTag motion)||motion.elements().size()!=3)return false;
        String[] path=template.split("/");
        String type=path[1].equals("snowy")?"snow":path[1];
        String profession=path[4].equals("nitwit")?"nitwit":"none";
        if(!data.children().equals(Map.of("type",new StringTag("minecraft:"+type),
                "profession",new StringTag("minecraft:"+profession),"level",new IntTag(1)))
                ||!new FloatTag(20).equals(source.get("Health"))
                ||!flag(true).equals(source.get("PersistenceRequired")))return false;
        for(String key:List.of("Age","ForcedAge","Leashed","HurtByTimestamp","DeathTime","HurtTime","Xp",
                "Dimension","food_level","lastRestock","AbsorptionAmount","FallFlying","Invulnerable",
                "PortalCooldown","fall_distance"))if(number(source.get(key),-1).doubleValue()!=0)return false;
        if(!motion.elements().equals(List.of(new DoubleTag(0),new DoubleTag(-0.0784000015258789),new DoubleTag(0)))
                ||!new ShortTag((short)-1).equals(source.get("Fire"))
                ||!new ShortTag((short)300).equals(source.get("Air"))
                ||!flag(true).equals(source.get("OnGround")))return false;

        // Loaded VillagerData is finalized already, independent of the
        // decoration biome. Loading setBaby(false) has materialized speed.
        var random=region.regionRandom();
        var attrs=new ArrayList<Tag>();
        attrs.add(savedAttribute("minecraft:movement_speed",(double).23f,List.of()));
        attrs.add(savedAttribute("minecraft:follow_range",35,
                List.of(savedModifier(BONUS,random.triangle(0,0.11485000000000001),"add_multiplied_base"))));
        boolean left=random.nextFloat()<.05f;
        random.nextFloat(); // CanPickUpLoot = false at zero special difficulty
        boolean baby=random.nextFloat()<.05f;
        // Detached nearby-chicken lookup is empty. Keep the two exact
        // short-circuit draws; a new mount still needs its own source owner.
        if(baby&&random.nextFloat()>=.05f&&random.nextFloat()<.05f)
            throw new UnsupportedOperationException("stock village zombie requires native mount owner");
        random.nextFloat(); // doors
        random.nextFloat(); // armor
        var equipment=new HashMap<String,Tag>();
        if(random.nextFloat()<.01f){
            String weapon=switch(random.nextInt(6)){case 0->"iron_sword";case 1->"iron_spear";default->"iron_shovel";};
            equipment.put("mainhand",stockEquipment(weapon));
            random.nextFloat(); // no enchant at zero special difficulty
        }

        var tags=freshEntity(id,x,y,z,yaw);
        tags.put("Motion",motion);
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        tags.put("Fire",source.get("Fire"));
        tags.put("OnGround",source.get("OnGround"));
        var own=assignUuid(region,at,159,tags);
        attrs.add(savedAttribute("minecraft:spawn_reinforcements",own.nextDouble()*(double).1f,List.of()));
        attrs.add(savedAttribute("minecraft:knockback_resistance",0,
                List.of(savedModifier(BONUS,own.nextDouble()*(double).05f,"add_value"))));
        own.nextDouble();
        own.nextFloat();
        addLiving(tags,20,new ListTag(10,attrs),true,left,Map.of(),equipment);
        tags.put("IsBaby",flag(baby));
        tags.put("CanBreakDoors",flag(false));
        var saved=new HashMap<String,Tag>();
        saved.put("type",data.children().get("type"));
        saved.put("profession",data.children().get("profession"));
        saved.put("level",data.children().get("level"));
        tags.put("VillagerData",new CompoundTag(saved));
        tags.put("VillagerDataFinalized",flag(true));
        tags.put("Gossips",new ListTag(0,List.of()));
        tags.put("ConversionTime",new IntTag(-1));
        tags.put("Xp",new IntTag(0));
        region.addEntity(at,new CompoundTag(tags));
        return true;
    }

    /** The igloo bottom's two actual stock anchors are loaded, not
     * finalized. This does not use the region random or add a live mob owner. */
    static boolean placeLoadedIglooMob(FeatureRegion region,FeatureRegion.Pos at,String id,Map<String,Tag> source,
                                       double x,double y,double z,float yaw,float pitch){
        boolean villager=id.equals("minecraft:villager"),zombie=id.equals("minecraft:zombie_villager");
        if(!villager&&!zombie)return false;
        // Only the existing stock cleric / uncured zombie-cleric saved shape.
        if(!(source.get("VillagerData") instanceof CompoundTag v)
                ||!new StringTag("minecraft:cleric").equals(v.children().get("profession"))
                ||!new StringTag("minecraft:plains").equals(v.children().get("type"))
                ||!new IntTag(1).equals(v.children().get("level"))
                ||source.containsKey("Passengers")||source.containsKey("equipment")||source.containsKey("active_effects")
                ||source.containsKey("leash")||source.containsKey("CustomName")||source.containsKey("ConversionPlayer")
                ||source.containsKey("Gossips")||source.containsKey("Brain")
                ||savedFlag(source,"IsBaby").value()!=0||savedFlag(source,"CanBreakDoors").value()!=0)return false;
        if(zombie&&(number(source.get("ConversionTime"),-1).intValue()!=-1
                ||source.containsKey("Offers")||source.containsKey("Inventory")))return false;
        CompoundTag offers=null;
        if(villager){
            if(!(source.get("Inventory") instanceof ListTag inv)||!inv.elements().isEmpty())return false;
            offers=iglooOffers(source.get("Offers"));
            if(offers==null)return false;
        }
        if(!(source.get("attributes") instanceof ListTag raw))return false;
        var instances=new ArrayList<Tag>();
        var names=new java.util.HashSet<String>();
        float maximum=20;
        for(Tag item:raw.elements()){
            if(!(item instanceof CompoundTag attribute)
                    ||!(attribute.children().get("id") instanceof StringTag attr)
                    ||!(attribute.children().get("base") instanceof DoubleTag base)
                    ||!Double.isFinite(base.value())||!names.add(attr.value()))return false;
            var mods=new ArrayList<Tag>();
            if(attribute.children().get("modifiers") instanceof ListTag modifiers){
                for(Tag m:modifiers.elements()){
                    if(!(m instanceof CompoundTag mod)||!(mod.children().get("id") instanceof StringTag modId)
                            ||!(mod.children().get("amount") instanceof DoubleTag amount)
                            ||!(mod.children().get("operation") instanceof StringTag op)||!Double.isFinite(amount.value())
                            ||!List.of("add_value","add_multiplied_base","add_multiplied_total").contains(op.value()))return false;
                    mods.add(savedModifier(modId.value(),amount.value(),op.value()));
                }
            }else if(attribute.children().containsKey("modifiers"))return false;
            if(attr.value().equals("minecraft:max_health"))maximum=(float)base.value();
            instances.add(savedAttribute(attr.value(),base.value(),mods));
        }
        if(!Float.isFinite(maximum)||maximum<=0)return false;
        var tags=freshEntity(id,x,y,z,yaw);
        if(source.get("Motion") instanceof ListTag motion&&motion.elements().size()==3){
            var speeds=new ArrayList<Tag>();
            for(Tag axis:motion.elements()){
                double n=number(axis,0).doubleValue();
                speeds.add(new DoubleTag(Math.abs(n)>10?0:n));
            }
            tags.put("Motion",new ListTag(6,speeds));
        }
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        tags.put("fall_distance",new DoubleTag(number(source.get("fall_distance"),0).doubleValue()));
        tags.put("Fire",new ShortTag(number(source.get("Fire"),0).shortValue()));
        tags.put("Air",new ShortTag(number(source.get("Air"),300).shortValue()));
        tags.put("OnGround",savedFlag(source,"OnGround"));
        tags.put("Invulnerable",savedFlag(source,"Invulnerable"));
        tags.put("PortalCooldown",new IntTag(number(source.get("PortalCooldown"),0).intValue()));
        assignUuid(region,at,villager?145:159,tags);
        addLiving(tags,Math.clamp(number(source.get("Health"),maximum).floatValue(),0,maximum),
                new ListTag(instances.isEmpty()?0:10,instances),savedFlag(source,"PersistenceRequired").value()!=0,
                savedFlag(source,"LeftHanded").value()!=0);
        tags.put("HurtTime",new ShortTag(number(source.get("HurtTime"),0).shortValue()));
        tags.put("DeathTime",new ShortTag(number(source.get("DeathTime"),0).shortValue()));
        tags.put("AbsorptionAmount",new FloatTag(number(source.get("AbsorptionAmount"),0).floatValue()));
        tags.put("CanPickUpLoot",savedFlag(source,"CanPickUpLoot"));
        var data=new HashMap<String,Tag>();
        data.put("type",v.children().get("type"));data.put("profession",v.children().get("profession"));
        data.put("level",v.children().get("level"));
        tags.put("VillagerData",new CompoundTag(data));
        tags.put("VillagerDataFinalized",flag(true)); // actual loaded VillagerData, not a finalize draw
        tags.put("Xp",new IntTag(number(source.get("Xp"),0).intValue()));
        if(villager){
            tags.put("Age",new IntTag(number(source.get("Age"),0).intValue()));
            tags.put("ForcedAge",new IntTag(number(source.get("ForcedAge"),0).intValue()));
            tags.put("AgeLocked",savedFlag(source,"AgeLocked"));
            tags.put("FoodLevel",new ByteTag(number(source.get("FoodLevel"),0).byteValue()));
            tags.put("Gossips",new ListTag(0,List.of()));
            tags.put("Inventory",new ListTag(0,List.of()));
            tags.put("Offers",offers);
            tags.put("LastRestock",new LongTag(number(source.get("LastRestock"),0).longValue()));
            tags.put("LastGossipDecay",new LongTag(number(source.get("LastGossipDecay"),0).longValue()));
            tags.put("RestocksToday",new IntTag(number(source.get("RestocksToday"),0).intValue()));
        }else{
            tags.put("IsBaby",flag(false));
            tags.put("CanBreakDoors",flag(false));
            tags.put("ConversionTime",new IntTag(-1));
        }
        region.addEntity(at,new CompoundTag(tags));
        return true;
    }

    /** Native offers_saved retains the loaded stock offer fields and
     * writes them in MerchantOffer codec order. This narrow igloo lane
     * accepts ordinary stock item costs/results, not arbitrary components. */
    private static CompoundTag iglooOffers(Tag held){
        if(!(held instanceof CompoundTag offers)||offers.children().size()!=1
                ||!(offers.children().get("Recipes") instanceof ListTag recipes)
                ||recipes.elements().isEmpty()||recipes.elements().size()>16)return null;
        var saved=new ArrayList<Tag>();
        var keys=List.of("buy","buyB","sell","uses","maxUses","rewardExp","specialPrice","demand","priceMultiplier","xp");
        for(Tag item:recipes.elements()){
            if(!(item instanceof CompoundTag row)||!keys.containsAll(row.children().keySet())
                    ||!(row.children().get("buy") instanceof CompoundTag buy)
                    ||!(row.children().get("sell") instanceof CompoundTag sell)
                    ||!simpleIglooStack(buy)||!simpleIglooStack(sell))return null;
            var values=row.children();
            if(values.containsKey("buyB")&&!(values.get("buyB") instanceof CompoundTag second&&simpleIglooStack(second)))return null;
            for(String key:List.of("uses","maxUses","specialPrice","demand","xp"))
                if(values.containsKey(key)&&!(values.get(key) instanceof IntTag))return null;
            if(values.containsKey("rewardExp")&&!(values.get("rewardExp") instanceof ByteTag)
                    ||values.containsKey("priceMultiplier")&&!(values.get("priceMultiplier") instanceof FloatTag))return null;
            var fields=new HashMap<String,Tag>();
            for(String key:keys)if(values.containsKey(key))fields.put(key,values.get(key));
            saved.add(new CompoundTag(fields));
        }
        return new CompoundTag(Map.of("Recipes",new ListTag(10,saved)));
    }
    private static boolean simpleIglooStack(CompoundTag item){
        return item.children().size()==2&&item.children().get("id") instanceof StringTag id
                &&!id.value().equals("minecraft:air")&&item.children().get("count") instanceof IntTag count
                &&count.value()>0&&StockItemData.fromSaved(item).status()==StockItemData.Read.DecodedStatus.OK;
    }

    static boolean placeSavedStockMob(FeatureRegion region,FeatureRegion.Pos at,String id,Map<String,Tag> source,
                                      double x,double y,double z,float yaw,float pitch,boolean bastion) {
        int kind=switch(id) {
            case "minecraft:iron_golem" -> 73;
            case "minecraft:villager" -> 145;
            case "minecraft:cat" -> 21;
            case "minecraft:pig" -> 103;
            case "minecraft:cow" -> 30;
            case "minecraft:sheep" -> 116;
            case "minecraft:horse" -> 68;
            case "minecraft:camel" -> 19;
            case "minecraft:allay" -> 2;
            case "minecraft:piglin" -> bastion?104:-1;
            case "minecraft:piglin_brute" -> bastion?105:-1;
            case "minecraft:hoglin" -> bastion?66:-1;
            default -> -1;
        };
        boolean piglin=kind==104,brute=kind==105,hoglin=kind==66;
        boolean cow=kind==30,sheep=kind==116,horse=kind==68,camel=kind==19,allay=kind==2;
        boolean passive=cow||sheep||horse||camel||allay;
        // Only the loaded stock template's empty brain/listener/inventory
        // lane. This is the private generated sidecar owner, not live mob
        // admission or a generalized NBT loader.
        if(passive){
            if(source.containsKey("Brain")&&!(source.get("Brain") instanceof CompoundTag brain
                    &&brain.children().size()==1&&brain.children().get("memories") instanceof CompoundTag m
                    &&m.children().isEmpty()))return false;
            if(source.containsKey("listener")||source.containsKey("Inventory")||source.containsKey("Owner"))return false;
        }
        if(kind<0||source.containsKey("Passengers")||(!piglin&&!brute&&source.containsKey("equipment"))
                ||source.containsKey("active_effects")
                ||source.containsKey("leash")||source.containsKey("CustomName"))return false;
        var instances=new ArrayList<Tag>();
        boolean hasBonus=false;
        if(source.get("attributes") instanceof ListTag raw) {
            for(Tag tag:raw.elements()) {
                if(!(tag instanceof CompoundTag attribute)||!(attribute.children().get("id") instanceof StringTag attr)
                        ||!(attribute.children().get("base") instanceof DoubleTag base))return false;
                var mods=new ArrayList<Tag>();
                if(attribute.children().get("modifiers") instanceof ListTag modifiers){
                    for(Tag m:modifiers.elements()) {
                        if(!(m instanceof CompoundTag mod)||!(mod.children().get("id") instanceof StringTag modId)
                                ||!(mod.children().get("amount") instanceof DoubleTag amount)
                                ||!(mod.children().get("operation") instanceof StringTag op))return false;
                        if(attr.value().equals("minecraft:follow_range")&&modId.value().equals(BONUS))hasBonus=true;
                        mods.add(savedModifier(modId.value(),amount.value(),op.value()));
                    }
                }
                instances.add(savedAttribute(attr.value(),base.value(),mods));
            }
        }
        var random=region.regionRandom();
        var equipment=new HashMap<String,Tag>();
        var memories=new HashMap<String,Tag>();
        if((piglin||brute)&&source.get("equipment") instanceof CompoundTag worn) {
            for(String slot:List.of("mainhand","offhand","feet","legs","chest","head","body","saddle"))
                if(worn.children().get(slot) instanceof CompoundTag item)equipment.put(slot,item);
        }
        if(brute) {
            var home=new HashMap<String,Tag>();
            home.put("dimension",new StringTag("minecraft:the_nether"));
            home.put("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
            memories.put("minecraft:home",new CompoundTag(Map.of("value",new CompoundTag(home))));
            equipment.put("mainhand",stockEquipment("golden_axe"));
        }
        boolean piglinBaby=piglin&&savedFlag(source,"IsBaby").value()!=0;
        if(piglin) {
            var hunt=new HashMap<String,Tag>();
            hunt.put("value",flag(true));
            hunt.put("ttl",new LongTag(random.nextIntBetween(600,2400)));
            memories.put("minecraft:hunted_recently",new CompoundTag(hunt));
            if(!piglinBaby) {
                for(String slot:List.of("head","chest","legs","feet")) {
                    if(random.nextFloat()>=.1f)continue;
                    String armor=switch(slot) {case "head"->"helmet";case "chest"->"chestplate";case "legs"->"leggings";default->"boots";};
                    equipment.put(slot,stockEquipment("golden_"+armor));
                }
            }
            // A new generation region has no local-difficulty bonus, but still draws per occupied slot.
            for(String slot:List.of("mainhand","feet","legs","chest","head"))if(equipment.containsKey(slot))random.nextFloat();
            setSavedBase(instances,"minecraft:movement_speed",(double).35f,
                    piglinBaby?savedModifier("minecraft:baby",(double).2f,"add_multiplied_base"):null);
        }
        int hoglinAge=hoglin?number(source.get("Age"),0).intValue():0;
        if(hoglin) {
            if(random.nextFloat()<.2f)hoglinAge=-24000;
            if(hoglinAge<0)setSavedBase(instances,"minecraft:attack_damage",.5,null);
        }
        String farmVariant=null,farmSound=null;
        if(kind==103||cow) {
            String biome=region.biome(at);
            farmVariant=farmClimate(biome);
            random.nextInt(1);
            farmSound=cow?List.of("classic","moody").get(random.nextInt(2)):
                    List.of("big","classic","mini").get(random.nextInt(3));
        }
        int sheepColor=0,horseVariant=0;
        float loadedHealth=switch(kind){case 116->8;case 19->32;case 68->53;case 2->20;default->10;};
        if(passive){
            // The entity's health was loaded against its original maximum,
            // before a horse's finalized attributes change that maximum.
            for(var attr:instances){
                var row=(CompoundTag)attr;
                if(new StringTag("minecraft:max_health").equals(row.children().get("id")))
                    loadedHealth=(float)((DoubleTag)row.children().get("base")).value();
            }
        }
        if(sheep)sheepColor=sheepColor(farmClimate(region.biome(at)),random);
        if(horse){
            horseVariant=random.nextInt(7)|(random.nextInt(5)<<8);
            double max=15.0f+random.nextInt(8)+random.nextInt(9);
            double speed=((double).45f+random.nextDouble()*.3+random.nextDouble()*.3+random.nextDouble()*.3)*.25;
            double jump=(double).4f+random.nextDouble()*.2+random.nextDouble()*.2+random.nextDouble()*.2;
            replaceSavedBase(instances,"minecraft:max_health",max);
            replaceSavedBase(instances,"minecraft:movement_speed",speed);
            replaceSavedBase(instances,"minecraft:jump_strength",jump);
        }
        if(!hasBonus) {
            double amount=random.triangle(0,0.11485000000000001);
            var bonus=savedModifier(BONUS,amount,"add_multiplied_base");
            boolean found=false;
            for(int i=0;i<instances.size();i++) {
                var attr=(CompoundTag)instances.get(i);
                if(!new StringTag("minecraft:follow_range").equals(attr.children().get("id")))continue;
                var mods=new ArrayList<Tag>();
                if(attr.children().get("modifiers") instanceof ListTag list)mods.addAll(list.elements());
                mods.add(bonus);
                instances.set(i,savedAttribute("minecraft:follow_range",((DoubleTag)attr.children().get("base")).value(),mods));
                found=true;
                break;
            }
            if(!found)instances.add(savedAttribute("minecraft:follow_range",brute?12:16,List.of(bonus)));
        }
        boolean left=random.nextFloat()<.05f;
        var tags=freshEntity(id,x,y,z,yaw);
        if(source.get("Motion") instanceof ListTag motion&&motion.elements().size()==3) {
            var speeds=new ArrayList<Tag>();
            for(Tag axis:motion.elements()) {
                double v=number(axis,0).doubleValue();
                speeds.add(new DoubleTag(Math.abs(v)>10?0:v));
            }
            tags.put("Motion",new ListTag(6,speeds));
        }
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        tags.put("fall_distance",new DoubleTag(number(source.get("fall_distance"),0).doubleValue()));
        tags.put("Fire",new ShortTag(number(source.get("Fire"),0).shortValue()));
        tags.put("Air",new ShortTag(number(source.get("Air"),300).shortValue()));
        tags.put("OnGround",savedFlag(source,"OnGround"));
        tags.put("Invulnerable",savedFlag(source,"Invulnerable"));
        tags.put("PortalCooldown",new IntTag(number(source.get("PortalCooldown"),0).intValue()));
        assignUuid(region,at,kind,tags);
        for(String key:List.of("CustomNameVisible","Silent","NoGravity","Glowing","HasVisualFire")) {
            if(savedFlag(source,key).value()!=0)tags.put(key,flag(true));
        }
        for(String key:List.of("Tags","data"))if(source.containsKey(key))tags.put(key,source.get(key));
        float health=passive?loadedHealth:switch(kind) {case 73->100;case 145->20;case 104->16;case 105->50;case 66->40;default->10;};
        addLiving(tags,Math.clamp(number(source.get("Health"),health).floatValue(),0,health),
                new ListTag(instances.isEmpty()?0:10,instances),savedFlag(source,"PersistenceRequired").value()!=0,left,
                memories,equipment);
        tags.put("HurtTime",new ShortTag(number(source.get("HurtTime"),0).shortValue()));
        tags.put("DeathTime",new ShortTag(number(source.get("DeathTime"),0).shortValue()));
        tags.put("AbsorptionAmount",new FloatTag(number(source.get("AbsorptionAmount"),0).floatValue()));
        tags.put("current_impulse_context_reset_grace_time",new IntTag(number(source.get("current_impulse_context_reset_grace_time"),0).intValue()));
        tags.put("FallFlying",savedFlag(source,"FallFlying"));
        tags.put("CanPickUpLoot",savedFlag(source,"CanPickUpLoot"));
        if(piglin||brute||hoglin) {
            if(hoglin) {
                tags.put("Age",new IntTag(hoglinAge));
                tags.put("ForcedAge",new IntTag(number(source.get("ForcedAge"),0).intValue()));
                tags.put("AgeLocked",savedFlag(source,"AgeLocked"));
                tags.put("InLove",new IntTag(number(source.get("InLove"),0).intValue()));
                if(source.get("LoveCause") instanceof IntArrayTag love&&love.value().length==4)tags.put("LoveCause",love);
                tags.put("IsImmuneToZombification",savedFlag(source,"IsImmuneToZombification"));
                tags.put("TimeInOverworld",new IntTag(number(source.get("TimeInOverworld"),0).intValue()));
                tags.put("CannotBeHunted",savedFlag(source,"CannotBeHunted"));
            } else {
                tags.put("CanPickUpLoot",flag(!source.containsKey("CanPickUpLoot")||savedFlag(source,"CanPickUpLoot").value()!=0));
                tags.put("IsImmuneToZombification",savedFlag(source,"IsImmuneToZombification"));
                tags.put("TimeInOverworld",new IntTag(number(source.get("TimeInOverworld"),0).intValue()));
                if(piglin) {
                    tags.put("IsBaby",flag(piglinBaby));
                    tags.put("CannotHunt",savedFlag(source,"CannotHunt"));
                    tags.put("Inventory",source.get("Inventory") instanceof ListTag inv?inv:new ListTag(0,List.of()));
                }
            }
        } else if(kind==73) {
            tags.put("PlayerCreated",savedFlag(source,"PlayerCreated"));
            tags.put("anger_end_time",new LongTag(number(source.get("anger_end_time"),-1).longValue()));
            if(source.get("angry_at") instanceof IntArrayTag angry&&angry.value().length==4)tags.put("angry_at",angry);
        } else if(allay) {
            tags.put("Inventory",new ListTag(0,List.of()));
            var listener=new LinkedHashMap<String,Tag>();
            listener.put("selector",new CompoundTag(Map.of("tick",new LongTag(-1))));
            listener.put("event_delay",new IntTag(0));
            tags.put("listener",new CompoundTag(listener));
            tags.put("DuplicationCooldown",new LongTag(number(source.get("DuplicationCooldown"),0).longValue()));
        } else {
            for(String name:List.of("Age","ForcedAge"))tags.put(name,new IntTag(number(source.get(name),0).intValue()));
            tags.put("AgeLocked",savedFlag(source,"AgeLocked"));
            if(kind!=145) {
                tags.put("InLove",new IntTag(number(source.get("InLove"),0).intValue()));
                if(source.get("LoveCause") instanceof IntArrayTag love&&love.value().length==4)tags.put("LoveCause",love);
            }
            if(kind==145) {
                tags.put("CanPickUpLoot",flag(!source.containsKey("CanPickUpLoot")||savedFlag(source,"CanPickUpLoot").value()!=0));
                if(source.get("Offers") instanceof CompoundTag offers)tags.put("Offers",offers);
                tags.put("Inventory",source.get("Inventory") instanceof ListTag inv?inv:new ListTag(0,List.of()));
                var v=new HashMap<String,Tag>();
                var data=source.get("VillagerData") instanceof CompoundTag c?c.children():Map.<String,Tag>of();
                v.put("type",data.getOrDefault("type",new StringTag("minecraft:"+villagerType(region.biome(at)))));
                v.put("profession",data.getOrDefault("profession",new StringTag("minecraft:none")));
                v.put("level",new IntTag(number(data.get("level"),1).intValue()));
                tags.put("VillagerData",new CompoundTag(v));
                tags.put("VillagerDataFinalized",flag(true));
                tags.put("FoodLevel",new ByteTag(number(source.get("FoodLevel"),0).byteValue()));
                tags.put("Gossips",source.get("Gossips") instanceof ListTag g?g:new ListTag(0,List.of()));
                tags.put("Xp",new IntTag(number(source.get("Xp"),0).intValue()));
                tags.put("LastRestock",new LongTag(number(source.get("LastRestock"),0).longValue()));
                tags.put("LastGossipDecay",new LongTag(number(source.get("LastGossipDecay"),0).longValue()));
                tags.put("RestocksToday",new IntTag(number(source.get("RestocksToday"),0).intValue()));
            } else if(kind==21) {
                if(source.get("Owner") instanceof IntArrayTag owner&&owner.value().length==4)tags.put("Owner",owner);
                tags.put("Sitting",savedFlag(source,"Sitting"));
                tags.put("CollarColor",new ByteTag(number(source.get("CollarColor"),14).byteValue()));
                String name=List.of("all_black","black","british_shorthair","calico","jellie","persian",
                        "ragdoll","red","siamese","tabby","white").get(random.nextInt(11));
                tags.put("variant",new StringTag("minecraft:"+name));
                tags.put("sound_variant",new StringTag(random.nextInt(2)==0?"minecraft:classic":"minecraft:royal"));
            } else if(cow) {
                tags.put("variant",new StringTag("minecraft:"+farmVariant));
                tags.put("sound_variant",new StringTag("minecraft:"+farmSound));
            } else if(sheep) {
                tags.put("Color",new ByteTag((byte)sheepColor));
                tags.put("Sheared",savedFlag(source,"Sheared"));
            } else if(horse||camel) {
                tags.put("EatingHaystack",savedFlag(source,"EatingHaystack"));
                tags.put("Bred",savedFlag(source,"Bred"));
                tags.put("Temper",new IntTag(number(source.get("Temper"),0).intValue()));
                tags.put("Tame",camel?flag(true):savedFlag(source,"Tame"));
                if(horse)tags.put("Variant",new IntTag(horseVariant));
                // The detached generation owner currently has fresh game time 0.
                else tags.put("LastPoseTick",new LongTag(0));
            } else {
                tags.put("variant",new StringTag("minecraft:"+farmVariant));
                tags.put("sound_variant",new StringTag("minecraft:"+farmSound));
                var steering=new HashMap<String,Tag>();
                var data=source.get("item_based_steering") instanceof CompoundTag c?c.children():Map.<String,Tag>of();
                steering.put("boosting",savedFlag(data,"boosting"));
                steering.put("boost_time",new IntTag(number(data.get("boost_time"),0).intValue()));
                steering.put("boost_time_total",new IntTag(number(data.get("boost_time_total"),0).intValue()));
                tags.put("item_based_steering",new CompoundTag(steering));
            }
        }
        region.addEntity(at,new CompoundTag(tags));
        return true;
    }

    private static CompoundTag stockEquipment(String item) {
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+item));
        fields.put("count",new IntTag(1));
        return new CompoundTag(fields);
    }

    private static void setSavedBase(List<Tag> instances,String id,double fallback,CompoundTag baby) {
        for(int i=0;i<instances.size();i++) {
            var value=(CompoundTag)instances.get(i);
            if(!new StringTag(id).equals(value.children().get("id")))continue;
            var mods=new ArrayList<Tag>();
            if(value.children().get("modifiers") instanceof ListTag list) {
                for(Tag row:list.elements()) {
                    var modifier=(CompoundTag)row;
                    if(!new StringTag("minecraft:baby").equals(modifier.children().get("id")))mods.add(row);
                }
            }
            if(baby!=null)mods.add(baby);
            double base=id.equals("minecraft:movement_speed")?number(value.children().get("base"),fallback).doubleValue():fallback;
            instances.set(i,savedAttribute(id,base,mods));
            return;
        }
        instances.add(savedAttribute(id,fallback,baby==null?List.of():List.of(baby)));
    }

    private static void replaceSavedBase(List<Tag> instances,String id,double base){
        for(int i=0;i<instances.size();i++){
            var row=(CompoundTag)instances.get(i);
            if(!new StringTag(id).equals(row.children().get("id")))continue;
            var mods=row.children().get("modifiers") instanceof ListTag l?l.elements():List.<Tag>of();
            instances.set(i,savedAttribute(id,base,mods));
            return;
        }
        instances.add(savedAttribute(id,base,List.of()));
    }

    private static int sheepColor(String climate,WorldgenRandomBits random){
        int pick=random.nextInt(100);
        if(pick<5)return climate.equals("warm")?7:climate.equals("cold")?8:15;
        if(pick<10)return climate.equals("warm")?8:7;
        if(pick<15)return climate.equals("temperate")?8:0;
        if(pick<18)return climate.equals("warm")?15:12;
        return random.nextInt(500)<499?(climate.equals("warm")?12:climate.equals("cold")?15:0):6;
    }

    // Expanded 26.4.1 stock warm/cold farm-animal biome tags.
    private static String farmClimate(String biome) {
        if(biome==null||!biome.startsWith("minecraft:"))return "temperate";
        return switch(biome.substring(10)) {
            case "cold_ocean","dappled_forest","deep_cold_ocean","deep_dark","deep_frozen_ocean",
                 "end_barrens","end_highlands","end_midlands","frozen_ocean","frozen_peaks",
                 "frozen_river","grove","ice_caves","ice_spikes","jagged_peaks",
                 "old_growth_pine_taiga","old_growth_spruce_taiga","small_end_islands","snowy_beach","snowy_plains",
                 "snowy_slopes","snowy_taiga","stony_peaks","taiga","the_end",
                 "windswept_forest","windswept_gravelly_hills","windswept_hills" -> "cold";
            case "badlands","bamboo_jungle","basalt_deltas","crimson_forest","deep_lukewarm_ocean",
                 "desert","eroded_badlands","jungle","lukewarm_ocean","mangrove_swamp",
                 "nether_wastes","savanna","savanna_plateau","soul_sand_valley","sparse_jungle",
                 "warm_ocean","warped_forest","windswept_savanna","wooded_badlands" -> "warm";
            default -> "temperate";
        };
    }

    private static Number number(Tag t,Number fallback) {
        var n=ChunkSidecarNbt.number(t);
        return n==null?fallback:n;
    }

    private static ByteTag savedFlag(Map<String,Tag> source,String key) {
        return flag(number(source.get(key),0).byteValue()!=0);
    }

    private static CompoundTag savedModifier(String id,double amount,String operation) {
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag(id));
        fields.put("amount",new DoubleTag(amount));
        fields.put("operation",new StringTag(operation));
        return new CompoundTag(fields);
    }

    private static CompoundTag savedAttribute(String id,double base,List<Tag> mods) {
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag(id));
        fields.put("base",new DoubleTag(base));
        if(!mods.isEmpty())fields.put("modifiers",new ListTag(10,mods));
        return new CompoundTag(fields);
    }

    private static HashMap<String,Tag> freshMob(FeatureRegion region,FeatureRegion.Pos at,String id,int type,
                                                float health,ListTag attributes,boolean persistent,boolean left) {
        var tags=freshEntity(id,at.x()+.5,at.y(),at.z()+.5,0);
        assignUuid(region,at,type,tags);
        addLiving(tags,health,attributes,persistent,left);
        return tags;
    }

    private static WorldgenRandom assignUuid(FeatureRegion region,FeatureRegion.Pos at,int type,HashMap<String,Tag> tags) {
        long packed=((long)at.x()&0x3ffffffL)<<38|((long)at.z()&0x3ffffffL)<<12|((long)at.y()&0xfffL);
        int ordinal=region.nextStructureMobOrdinal(packed,type);
        var rng=WorldgenRandom.legacy(mix(mix(region.seed()^packed)+((long)ordinal<<32|Integer.toUnsignedLong(type))));
        long high=(rng.nextLong()&~0xf000L)|0x4000L,low=(rng.nextLong()&0x3fffffffffffffffL)|Long.MIN_VALUE;
        tags.put("UUID",new IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low}));
        return rng;
    }

    private static void addLiving(HashMap<String,Tag> tags,float health,ListTag attributes,boolean persistent,boolean left) {
        addLiving(tags,health,attributes,persistent,left,Map.of(),Map.of());
    }

    private static void addLiving(HashMap<String,Tag> tags,float health,ListTag attributes,boolean persistent,boolean left,
                                  Map<String,Tag> memories,Map<String,Tag> equipment) {
        tags.put("Health",new FloatTag(health));
        tags.put("HurtTime",new ShortTag((short)0));
        tags.put("DeathTime",new ShortTag((short)0));
        tags.put("AbsorptionAmount",new FloatTag(0));
        tags.put("current_impulse_context_reset_grace_time",new IntTag(0));
        tags.put("attributes",attributes);
        tags.put("FallFlying",flag(false));
        tags.put("Brain",new CompoundTag(Map.of("memories",new CompoundTag(memories))));
        if(!equipment.isEmpty())tags.put("equipment",new CompoundTag(equipment));
        tags.put("CanPickUpLoot",flag(false));
        tags.put("PersistenceRequired",flag(persistent));
        tags.put("LeftHanded",flag(left));
    }

    /** Fresh marker from an official detached ocean ruin in the normal
     * generation cohort. Finalization uses the region's zero-special
     * difficulty stream; the placed body's attributes use its own seed. */
    static void spawnRuinDrownedMarker(FeatureRegion region,FeatureRegion.Pos at) {
        var random=region.regionRandom();
        var attrs=new ArrayList<Tag>();
        attrs.add(savedAttribute("minecraft:follow_range",35,
                List.of(savedModifier(BONUS,random.triangle(0,0.11485000000000001),"add_multiplied_base"))));
        boolean left=random.nextFloat()<.05f;
        random.nextFloat(); // no loot pickup at zero special difficulty
        boolean baby=random.nextFloat()<.05f;
        // setBaby acquires a movement-speed instance, but its baby bonus is
        // transient and absent from the native saved attribute row.
        if(baby) {
            attrs.add(savedAttribute("minecraft:movement_speed",(double).23f,List.of()));
            // The detached maker's nearby-chicken lookup is empty. On its
            // alternative positive draw the native body would ride a new
            // chicken, outside this ordinary unmounted parking owner.
            if(random.nextFloat()>=.05f && random.nextFloat()<.05f)
                throw new UnsupportedOperationException("stock drowned marker requires native mount owner");
        }
        random.nextFloat(); // door breaking
        String main=null;
        if(random.nextFloat()>.9f)main=random.nextInt(16)<10?"trident":"fishing_rod";
        if(main!=null)random.nextFloat(); // equipment enchantment
        boolean shell=random.nextFloat()<.03f;
        if("trident".equals(main)&&random.nextFloat()<.5f&&!baby
                &&!region.facts().resolve("worldgen/biome","#minecraft:more_frequent_drowned_spawns").contains(region.biome(at)))
            throw new UnsupportedOperationException("stock drowned marker requires native mount owner");

        var tags=freshEntity("minecraft:drowned",at.x()+.5,at.y(),at.z()+.5,0);
        var own=assignUuid(region,at,39,tags);
        attrs.add(savedAttribute("minecraft:spawn_reinforcements",own.nextDouble()*(double).1f,List.of()));
        attrs.add(savedAttribute("minecraft:knockback_resistance",0,
                List.of(savedModifier(BONUS,own.nextDouble()*(double).05f,"add_value"))));
        own.nextDouble(); // no extra follow bonus at zero special difficulty
        own.nextFloat(); // no leader bonus
        var equipment=new HashMap<String,Tag>();
        if(main!=null)equipment.put("mainhand",stockEquipment(main));
        if(shell) {
            equipment.put("offhand",stockEquipment("nautilus_shell"));
            tags.put("drop_chances",new CompoundTag(Map.of("offhand",new FloatTag(2))));
        }
        addLiving(tags,20,new ListTag(10,attrs),true,left,Map.of(),equipment);
        tags.put("IsBaby",flag(baby));tags.put("CanBreakDoors",flag(false));
        tags.put("FreezingTime",new IntTag(-1));tags.put("FrostbiteConversionTime",new IntTag(-1));
        region.addEntity(at,new CompoundTag(tags));
    }

    private static ByteTag flag(boolean value) {return new ByteTag((byte)(value?1:0));}

    private static void attributes(String id,Map<String,Tag> tags,WorldgenRandom random) {
        var saved=new LinkedHashMap<String,CompoundTag>();
        if(tags.get("attributes") instanceof ListTag list) {
            for(Tag value:list.elements()) {
                if(!(value instanceof CompoundTag c)||!(c.children().get("id") instanceof StringTag name))
                    throw new UnsupportedOperationException("invalid template mob attribute");
                if(saved.put(name.value(),c)!=null)
                    throw new UnsupportedOperationException("duplicate template mob attribute");
            }
        } else if(tags.containsKey("attributes")) throw new UnsupportedOperationException("invalid template attributes");
        var out=new ArrayList<Tag>();
        for(var base:StockStructureMobAttributes.forType(id)) {
            var fields=new LinkedHashMap<String,Tag>();
            var old=saved.remove(base.id());
            if(old!=null) fields.putAll(old.children());
            fields.putIfAbsent("id",new StringTag(base.id()));
            fields.putIfAbsent("base",new DoubleTag(base.value()));
            if(base.id().equals("minecraft:follow_range")) {
                var mods=new ArrayList<Tag>();
                if(fields.get("modifiers") instanceof ListTag list) mods.addAll(list.elements());
                else if(fields.containsKey("modifiers")) throw new UnsupportedOperationException("invalid template modifiers");
                boolean present=mods.stream().anyMatch(t->t instanceof CompoundTag c&&
                        c.children().get("id") instanceof StringTag s&&s.value().equals(BONUS));
                if(!present) {
                    double amount=random.triangle(0,0.11485000000000001);
                    mods.add(new CompoundTag(Map.of("id",new StringTag(BONUS),"amount",new DoubleTag(amount),
                            "operation",new StringTag("add_multiplied_base"))));
                }
                fields.put("modifiers",new ListTag(10,mods));
            }
            out.add(new CompoundTag(fields));
        }
        if(!saved.isEmpty()) throw new UnsupportedOperationException("unsupported template mob attributes: "+saved.keySet());
        tags.put("attributes",new ListTag(10,out));
    }

    private static String villagerType(String biome) {
        if(biome==null) throw new UnsupportedOperationException("missing structure biome");
        return switch(biome) {
            case "minecraft:badlands","minecraft:desert","minecraft:eroded_badlands","minecraft:wooded_badlands" -> "desert";
            case "minecraft:bamboo_jungle","minecraft:jungle","minecraft:sparse_jungle" -> "jungle";
            case "minecraft:savanna_plateau","minecraft:savanna","minecraft:windswept_savanna" -> "savanna";
            case "minecraft:deep_frozen_ocean","minecraft:frozen_ocean","minecraft:frozen_river","minecraft:ice_caves",
                 "minecraft:ice_spikes","minecraft:snowy_beach","minecraft:snowy_taiga","minecraft:snowy_plains",
                 "minecraft:grove","minecraft:snowy_slopes","minecraft:frozen_peaks","minecraft:jagged_peaks" -> "snow";
            case "minecraft:swamp","minecraft:mangrove_swamp" -> "swamp";
            case "minecraft:old_growth_spruce_taiga","minecraft:old_growth_pine_taiga","minecraft:windswept_gravelly_hills",
                 "minecraft:windswept_hills","minecraft:taiga","minecraft:windswept_forest" -> "taiga";
            default -> "plains";
        };
    }

    private static long mix(long n) {
        n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        n=(n^(n>>>27))*0x94d049bb133111ebL;
        return n^(n>>>31);
    }
}
