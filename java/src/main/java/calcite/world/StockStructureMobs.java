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

    private static HashMap<String,Tag> freshMob(FeatureRegion region,FeatureRegion.Pos at,String id,int type,
                                                float health,ListTag attributes,boolean persistent,boolean left) {
        var tags=freshEntity(id,at.x()+.5,at.y(),at.z()+.5,0);
        long packed=((long)at.x()&0x3ffffffL)<<38|((long)at.z()&0x3ffffffL)<<12|((long)at.y()&0xfffL);
        int ordinal=region.nextStructureMobOrdinal(packed,type);
        var rng=WorldgenRandom.legacy(mix(mix(region.seed()^packed)+((long)ordinal<<32|Integer.toUnsignedLong(type))));
        long high=(rng.nextLong()&~0xf000L)|0x4000L,low=(rng.nextLong()&0x3fffffffffffffffL)|Long.MIN_VALUE;
        tags.put("UUID",new IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low}));
        tags.put("Health",new FloatTag(health));
        tags.put("HurtTime",new ShortTag((short)0));
        tags.put("DeathTime",new ShortTag((short)0));
        tags.put("AbsorptionAmount",new FloatTag(0));
        tags.put("current_impulse_context_reset_grace_time",new IntTag(0));
        tags.put("attributes",attributes);
        tags.put("FallFlying",flag(false));
        tags.put("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of()))));
        tags.put("CanPickUpLoot",flag(false));
        tags.put("PersistenceRequired",flag(persistent));
        tags.put("LeftHanded",flag(left));
        return tags;
    }

    static void spawn(FeatureRegion region,FeatureRegion.Pos at,String id,boolean persistent) {
        double x=at.x()+.5,y=at.y(),z=at.z()+.5;
        var tags=new LinkedHashMap<String,Tag>();
        tags.put("id",new StringTag(id));
        tags.put("Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z))));
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        tags.put("PersistenceRequired",flag(persistent));
        UUID uuid=finish(id,tags,region,x,y,z);
        long hi=uuid.getMostSignificantBits(),lo=uuid.getLeastSignificantBits();
        tags.put("UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}));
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
