package calcite.world;

// Detached save projection from pinned MIT Calcite worldgen/block_entities.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static calcite.world.BlockEntitySaveOracle.*;
import static calcite.world.BlockSavedItems.*;

final class BlockSavedSpawners {
    private static final String M="minecraft:";
    private static final String VAULT_LOOT=M+"chests/trial_chambers/reward";
    private static final String TRIAL_LOOT=M+"spawners/trial_chamber/";
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final Set<String> EQUIPMENT=Set.of("mainhand","offhand","feet","legs","chest","head","body","saddle");

    // Built-in original Calcite full-config names, world/trial_spawner.calx:builtin_config_id.
    private static final Set<String> TRIAL_BASES=Set.of(
            "breeze","melee/husk","melee/spider","melee/zombie","ranged/poison_skeleton","ranged/skeleton",
            "ranged/stray","slow_ranged/poison_skeleton","slow_ranged/skeleton","slow_ranged/stray",
            "small_melee/baby_zombie","small_melee/cave_spider","small_melee/silverfish","small_melee/slime");

    private BlockSavedSpawners() {}

    static void mob(Map<String,Tag> out,Reader data) {
        Number delay=data.numeric("Delay");
        short ticks=delay==null?20:delay instanceof Double||delay instanceof Float
                ? (short)Math.clamp(Math.floor(delay.doubleValue()),Short.MIN_VALUE,Short.MAX_VALUE) : delay.shortValue();
        out.put("Delay",new ShortTag(ticks));

        Tag raw=data.tags.get("SpawnData");
        Decoded next=raw==null?new Decoded(null,null):spawn(raw,false);
        if(next.error()!=null) data.failed("SpawnData",raw,next.error());
        Tag potentials=data.tags.get("SpawnPotentials");
        Decoded spawns=potentials==null?new Decoded(null,null):weighted(potentials,false);
        if(spawns.error()!=null) data.failed("SpawnPotentials",potentials,spawns.error());
        for(var field:List.of(new IntField("MinSpawnDelay",200),new IntField("MaxSpawnDelay",800),
                new IntField("SpawnCount",4),new IntField("MaxNearbyEntities",6),
                new IntField("RequiredPlayerRange",16),new IntField("SpawnRange",4)))
            out.put(field.name,new ShortTag((short)data.integer(field.name,field.fallback)));
        if(next.value()!=null) out.put("SpawnData",next.value());
        Tag initial=next.value()==null?new CompoundTag(Map.of("entity",EMPTY)):next.value();
        out.put("SpawnPotentials",spawns.value()==null?tags(List.of(weightedEntry(initial,1))):spawns.value());
    }

    static void trial(Map<String,Tag> out,Reader data) {
        var f=data.tags;
        for(String key:List.of("registered_players","current_mobs"))
            add(out,key,uuids(f.get(key),true));
        for(String key:List.of("cooldown_ends_at","next_mob_spawns_at"))
            putLong(out,f,key);
        int total=integer(f,"total_mobs_spawned",0);
        if(total>0) out.put("total_mobs_spawned",new IntTag(total));
        if(f.containsKey("spawn_data")) add(out,"spawn_data",spawn(f.get("spawn_data"),true).value());
        add(out,"ejecting_loot_table",id(f.get("ejecting_loot_table")).value());
        var errors=new ArrayList<String>();
        for(String key:List.of("normal_config","ominous_config")) {
            Tag raw=f.get(key);
            if(raw instanceof CompoundTag full) {
                var configErrors=new ArrayList<String>();
                var codec=trialConfig(full,configErrors);
                if(!configErrors.isEmpty()) errors.add(join(configErrors));
                if(!codec.children().isEmpty()) out.put(key,codec);
            } else if(raw instanceof StringTag) {
                var name=id(raw);
                if(name.value() instanceof StringTag text) {
                    if(trialName(text.value())) out.put(key,text);
                    else errors.add("Failed to get element "+text.value()+" from registry minecraft:trial_spawner");
                } else errors.add(notMap(raw));
            } else if(raw!=null) errors.add(notMap(raw));
        }
        addRangeError(f,errors,"target_cooldown_length",0,Integer.MAX_VALUE,true);
        addRangeError(f,errors,"required_player_range",1,128,false);
        if(!errors.isEmpty()) data.problems.add("Failed to decode from map: "+join(errors));
        keepInt(out,f,"target_cooldown_length",36000,0,Integer.MAX_VALUE);
        keepInt(out,f,"required_player_range",14,1,128);
    }

    private static boolean trialName(String name) {
        String prefix=M+"trial_chamber/";
        int end=name.lastIndexOf('/');
        return name.startsWith(prefix) && end>=prefix.length()
                && (name.endsWith("/normal") || name.endsWith("/ominous"))
                && TRIAL_BASES.contains(name.substring(prefix.length(),end));
    }

    private static CompoundTag trialConfig(CompoundTag raw,List<String> errors) {
        var f=raw.children(); var out=new HashMap<String,Tag>();
        addRangeError(f,errors,"spawn_range",1,128,false);
        keepInt(out,f,"spawn_range",4,1,128);
        keepInt(out,f,"ticks_between_spawn",40,0,Integer.MAX_VALUE);
        for(var field:List.of(new IntField("total_mobs",6),new IntField("simultaneous_mobs",2),
                new IntField("total_mobs_added_per_player",2),new IntField("simultaneous_mobs_added_per_player",1))) {
            Number d=number(f.get(field.name));
            if(f.containsKey(field.name)) {
                if(d==null) errors.add("Not a number");
                else if(!(d.floatValue()>=0 && d.floatValue()<=Float.MAX_VALUE))
                    errors.add("Value "+d.floatValue()+" outside of range [0.0:3.4028235E38]");
            }
            if(d!=null && d.floatValue()>=0 && d.floatValue()<=Float.MAX_VALUE && d.floatValue()!=field.fallback)
                out.put(field.name,new FloatTag(d.floatValue()));
        }
        addRangeError(f,errors,"ticks_between_spawn",0,Integer.MAX_VALUE,false);
        Tag spawns=f.get("spawn_potentials");
        var spawnList=spawns==null?new Decoded(null,null):weighted(spawns,false);
        if(spawnList.error()!=null) errors.add(spawnList.error());
        if(spawns instanceof ListTag && spawnList.value() instanceof ListTag value && !value.elements().isEmpty())
            out.put("spawn_potentials",value);
        Tag loot=f.get("loot_tables_to_eject");
        var lootList=loot==null?new Decoded(null,null):weighted(loot,true);
        if(lootList.error()!=null) errors.add(lootList.error());
        if(loot instanceof ListTag && lootList.value() instanceof ListTag value) {
            var defaults=List.of(weightedEntry(new StringTag(TRIAL_LOOT+"consumables"),1),weightedEntry(new StringTag(TRIAL_LOOT+"key"),1));
            if(!value.elements().equals(defaults)) out.put("loot_tables_to_eject",value);
        }
        var drop=id(f.get("items_to_drop_when_ominous"));
        if(f.containsKey("items_to_drop_when_ominous")&&drop.error()!=null) errors.add(drop.error());
        if(drop.value() instanceof StringTag choice
                && !choice.value().equals(TRIAL_LOOT+"items_to_drop_when_ominous"))
            out.put("items_to_drop_when_ominous",choice);
        return new CompoundTag(out);
    }

    private static Decoded weighted(Tag raw,boolean loot) {
        var entries=elements(raw);
        if(entries==null) return new Decoded(null,"Not a list: "+print(raw));
        var kept=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        if(entries.size()>4096) throw new UnsupportedOperationException("detached spawn potentials bound");
        for(Tag entry:entries) {
            Tag one=BlockSavedText.unwrap(entry);
            if(!(one instanceof CompoundTag map)) {
                errors.add(notMap(one)); continue;
            }
            Tag meaning=map.children().get("data"), weight=map.children().get("weight");
            Decoded read=meaning==null?new Decoded(null,missing(map,"data")):loot?id(meaning):spawn(meaning,false);
            if(read.error()!=null) errors.add(read.error());
            Number n=number(weight);
            if(weight==null) errors.add(missing(map,"weight"));
            else if(n==null) errors.add("Not a number");
            else if(n.intValue()<0) errors.add("Value must be non-negative: "+n.intValue());
            else if(read.value()!=null) kept.add(weightedEntry(read.value(),n.intValue()));
        }
        return new Decoded(tags(kept),join(errors));
    }

    private static Tag weightedEntry(Tag value,int weight) {
        return new CompoundTag(Map.of("data",value,"weight",new IntTag(weight)));
    }

    private static Decoded spawn(Tag raw,boolean whole) {
        if(!(raw instanceof CompoundTag map)) return new Decoded(null,notMap(raw));
        var fields=map.children();
        var errors=new ArrayList<String>();
        var out=new HashMap<String,Tag>();
        Tag entity=fields.get("entity");
        if(entity==null) errors.add(missing(map,"entity"));
        else if(entity instanceof CompoundTag e) {
            var current=new HashMap<String,Tag>(e.children());
            Tag name=id(current.remove("id")).value();
            if(name!=null) current.put("id",name);
            out.put("entity",new CompoundTag(current));
        } else errors.add("Not a compound tag: "+print(entity));
        if(fields.containsKey("custom_spawn_rules")) put(out,errors,"custom_spawn_rules",rules(fields.get("custom_spawn_rules")));
        if(fields.containsKey("equipment")) put(out,errors,"equipment",equipment(fields.get("equipment")));
        return new Decoded(out.containsKey("entity") && (!whole||errors.isEmpty())?new CompoundTag(out):null,join(errors));
    }

    private static Decoded rules(Tag raw) {
        if(!(raw instanceof CompoundTag map)) return new Decoded(null,notMap(raw));
        var fields=new HashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for(String key:List.of("block_light_limit","sky_light_limit")) {
            int[] pair=range(map.children().get(key));
            if(pair==null || pair[0]==0 && pair[1]==15) continue;
            if(pair[0]<0 || pair[1]>15) errors.add("Light values must be withing range [0, 15]");
            else if(pair[0]==pair[1]) fields.put(key,new IntTag(pair[0]));
            else fields.put(key,new ListTag(3,List.of(new IntTag(pair[0]),new IntTag(pair[1]))));
        }
        return new Decoded(errors.isEmpty()?new CompoundTag(fields):null,
                errors.isEmpty()?null:String.join("; ",errors));
    }

    private static int[] range(Tag raw) {
        Number lo=null,hi=null;
        if(raw instanceof CompoundTag map) {
            lo=number(map.children().get("min_inclusive")); hi=number(map.children().get("max_inclusive"));
        } else if(raw instanceof ListTag || raw instanceof IntArrayTag) {
            var list=elements(raw);
            if(list.size()==2) { lo=number(BlockSavedText.unwrap(list.get(0)));hi=number(BlockSavedText.unwrap(list.get(1))); }
        } else lo=hi=number(raw);
        return lo!=null && hi!=null && lo.intValue()<=hi.intValue()?new int[]{lo.intValue(),hi.intValue()}:null;
    }

    private static Decoded equipment(Tag raw) {
        if(!(raw instanceof CompoundTag map)) return new Decoded(null,notMap(raw));
        var fields=map.children();
        var errors=new ArrayList<String>();
        var out=new HashMap<String,Tag>();
        put(out,errors,"loot_table",fields.containsKey("loot_table")?id(fields.get("loot_table")):new Decoded(null,missing(map,"loot_table")));
        Tag chance=fields.get("slot_drop_chances");
        if(chance instanceof CompoundTag chances) {
            var kept=new HashMap<String,Tag>();
            var missed=new HashMap<String,Tag>();
            var bad=new ArrayList<String>();
            for(var e:chances.children().entrySet()) {
                Number n=number(e.getValue());
                String why=EQUIPMENT.contains(e.getKey())?null:"Unknown element name: "+e.getKey();
                if(n==null) why=why==null?"Not a number":"Not a number; "+why;
                if(why!=null) { bad.add(why);missed.put(e.getKey(),e.getValue()); }
                else kept.put(e.getKey(),new FloatTag(n.floatValue()));
            }
            if(!bad.isEmpty()) errors.add(mapError(bad,missed));
            if(!kept.isEmpty()) out.put("slot_drop_chances",kept.size()==8 && kept.values().stream().distinct().count()==1
                    ? kept.values().iterator().next():new CompoundTag(kept));
        } else if(chance!=null) {
            Number n=number(chance);
            if(n!=null) out.put("slot_drop_chances",new FloatTag(n.floatValue()));
            else errors.add(either("Not a number",notMap(chance)));
        }
        return new Decoded(out.containsKey("loot_table")?new CompoundTag(out):null,join(errors));
    }

    static void vault(Map<String,Tag> out,Reader data) {
        var f=data.tags;
        var server=new HashMap<String,Tag>();
        var config=new HashMap<String,Tag>();
        var shared=new HashMap<String,Tag>();
        Tag serverRaw=f.get("server_data");
        if(serverRaw instanceof CompoundTag serverMap) {
            var in=serverMap.children();
            add(server,"rewarded_players",uuids(in.get("rewarded_players"),false));
            putLong(server,in,"state_updating_resumes_at");
            if(in.get("items_to_eject") instanceof ListTag list && !list.elements().isEmpty()) {
                var items=new ArrayList<Tag>();
                for(Tag raw:list.elements()) {
                    var decoded=stack(BlockSavedText.unwrap(raw));
                    if(decoded.error()!=null || decoded.value()==null) { items.clear();break; }
                    items.add(decoded.value());
                }
                if(!items.isEmpty()) server.put("items_to_eject",tags(items));
            }
        } else if(serverRaw!=null) data.failed("server_data",serverRaw,notMap(serverRaw));
        Tag configRaw=f.get("config");
        boolean fresh=true;
        if(configRaw instanceof CompoundTag configMap) {
            var in=configMap.children();
            double activation=decimal(in,"activation_range",4), deactivation=decimal(in,"deactivation_range",4.5);
            if(activation>deactivation)
                data.failed("config",configRaw,"Activation range must ("+activation+") be less or equal to deactivation range ("+deactivation+")");
            else {
                fresh=false;
                if(activation!=4) config.put("activation_range",new DoubleTag(activation));
                if(deactivation!=4.5) config.put("deactivation_range",new DoubleTag(deactivation));
                if(id(in.get("loot_table")).value() instanceof StringTag table && !table.value().equals(VAULT_LOOT))
                    config.put("loot_table",table);
                add(config,"override_loot_table_to_display",id(in.get("override_loot_table_to_display")).value());
                add(config,"key_item",lenientStack(in.get("key_item")));
            }
        } else if(configRaw!=null) data.failed("config",configRaw,notMap(configRaw));
        if(fresh) config.put("key_item",new CompoundTag(Map.of("count",new IntTag(1),"id",new StringTag(M+"trial_key"))));
        Tag sharedRaw=f.get("shared_data");
        if(sharedRaw instanceof CompoundTag s) {
            var in=s.children();
            add(shared,"display_item",lenientStack(in.get("display_item")));
            add(shared,"connected_players",uuids(in.get("connected_players"),false));
            double range=decimal(in,"connected_particles_range",4.5);
            if(range!=4.5) shared.put("connected_particles_range",new DoubleTag(range));
        } else if(sharedRaw!=null) data.failed("shared_data",sharedRaw,notMap(sharedRaw));
        out.put("server_data",new CompoundTag(server));
        out.put("config",new CompoundTag(config));
        out.put("shared_data",new CompoundTag(shared));
    }

    private static Tag lenientStack(Tag tag) {
        if(tag==null) return null;
        var value=stack(tag);
        return value.error()==null?value.value():null;
    }

    private static Tag uuids(Tag tag,boolean hashed) {
        if(!(tag instanceof ListTag list) || list.elements().isEmpty()) return null;
        if(list.elements().size()>4096) throw new UnsupportedOperationException("detached saved UUID set bound");
        var seen=new LinkedHashSet<IntArrayTag>();
        for(Tag each:list.elements()) {
            var reader=new Reader(Map.of("uuid",BlockSavedText.unwrap(each)));
            int[] value=reader.vector("uuid",4);
            if(value==null || !reader.problems.isEmpty()) return null;
            seen.add(new IntArrayTag(value));
        }
        var values=new ArrayList<Tag>(seen);
        if(hashed) {
            int size=16;
            while(seen.size()>size*3/4) size*=2;
            final int mask=size-1;
            values.sort(Comparator.comparingInt(tagValue -> {
                int[] v=((IntArrayTag)tagValue).value();
                int hash=v[0]^v[1]^v[2]^v[3];
                return (hash ^ hash>>>16)&mask;
            }));
        }
        return new ListTag(11,values);
    }

    private static Decoded id(Tag raw) {
        if(!(raw instanceof StringTag name)) return new Decoded(null,"Not a string");
        var parsed=parseId(name.value());
        return parsed.error()==null?new Decoded(new StringTag(parsed.id()),null)
                :new Decoded(null,identifierError(name.value(),parsed));
    }

    private static ListTag tags(List<Tag> entries) { return new ListTag(entries.isEmpty()?0:10,entries); }
    private static void add(Map<String,Tag> out,String key,Tag tag) { if(tag!=null) out.put(key,tag); }
    private static void addRangeError(Map<String,Tag> fields,List<String> errors,String name,int min,int max,boolean nonNegative) {
        if(!fields.containsKey(name)) return;
        Number n=number(fields.get(name));
        if(n==null) errors.add("Not a number");
        else if(n.intValue()<min || n.intValue()>max)
            errors.add(nonNegative?"Value must be non-negative: "+n.intValue():"Value "+n.intValue()+" outside of range ["+min+":"+max+"]");
    }
    private static void keepInt(Map<String,Tag> out,Map<String,Tag> in,String key,int fallback,int min,int max) {
        int v=integer(in,key,fallback);
        if(v!=fallback && v>=min && v<=max) out.put(key,new IntTag(v));
    }
    private static void putLong(Map<String,Tag> out,Map<String,Tag> in,String key) {
        Number n=number(in.get(key));
        if(n!=null && n.longValue()!=0) out.put(key,new LongTag(n.longValue()));
    }
    private static int integer(Map<String,Tag> in,String key,int fallback) {
        Number n=number(in.get(key));
        return n==null?fallback:n.intValue();
    }
    private static double decimal(Map<String,Tag> in,String key,double fallback) {
        Number n=number(in.get(key));
        return n==null?fallback:n.doubleValue();
    }
    private record IntField(String name,int fallback) {}
}
