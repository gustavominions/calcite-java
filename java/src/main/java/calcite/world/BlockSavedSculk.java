package calcite.world;

// Detached data codecs from pinned MIT Calcite worldgen/block_entities.calx and world/vibrations.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import static calcite.world.BlockEntitySaveOracle.*;

final class BlockSavedSculk {
    private static final List<String> DIRECTIONS=List.of("down","up","north","south","west","east");

    // The complete pinned game_event registry, registry/builtin.calx:builtin_entries(0).
    private static final java.util.Set<String> EVENTS=java.util.Set.of(
            "block_activate", "block_attach", "block_change", "block_close", "block_deactivate",
            "block_destroy", "block_detach", "block_open", "block_place", "bounce", "container_close",
            "container_open", "drink", "eat", "elytra_glide", "entity_damage", "entity_die", "entity_dismount",
            "entity_interact", "entity_mount", "entity_place", "entity_action", "equip", "explode", "flap",
            "fluid_pickup", "fluid_place", "hit_ground", "instrument_play", "item_interact_finish",
            "item_interact_start", "jukebox_play", "jukebox_stop_play", "lightning_strike", "note_block_play",
            "prime_fuse", "projectile_land", "projectile_shoot", "sculk_sensor_tendrils_clicking", "shear",
            "shriek", "splash", "step", "swim", "teleport", "unequip", "resonate_1", "resonate_2", "resonate_3",
            "resonate_4", "resonate_5", "resonate_6", "resonate_7", "resonate_8", "resonate_9", "resonate_10",
            "resonate_11", "resonate_12", "resonate_13", "resonate_14", "resonate_15");

    private BlockSavedSculk() {}

    static void listener(Map<String,Tag> result,Reader data,boolean shrieker) {
        String first=shrieker?"warning_level":"last_vibration_frequency";
        result.put(first,new IntTag(data.integer(first,0)));
        var state=new HashMap<String,Tag>();
        var chosen=new HashMap<String,Tag>();
        long tick=-1;
        int delay=0;
        Tag raw=data.tags.get("listener");
        if(raw instanceof CompoundTag map) {
            var errors=new ArrayList<String>();
            Tag selector=map.children().get("selector");
            Number time=null;
            if(selector instanceof CompoundTag next) {
                Tag candidate=next.children().get("tick");
                time=number(candidate);
                if(candidate==null) errors.add(missing(next,"tick"));
                else if(time==null) errors.add("Not a number");
                if(time!=null) {
                    Tag event=vibration(next.children().get("event"));
                    if(event!=null) {
                        chosen.put("event",event);
                        tick=time.longValue();
                    }
                }
            } else if(selector==null) errors.add(missing(map,"selector"));
            else errors.add(BlockSavedItems.notMap(selector));
            Tag elapsed=map.children().get("event_delay");
            Number n=number(elapsed);
            if(elapsed!=null && n==null) errors.add("Not a number");
            else if(n!=null && n.intValue()<0) errors.add("Value must be non-negative: "+n.intValue());
            if(time!=null) {
                if(n!=null && n.intValue()>=0) delay=n.intValue();
                Tag event=vibration(map.children().get("event"));
                if(event!=null) state.put("event",event);
            }
            if(!errors.isEmpty()) data.failed("listener",raw,BlockSavedItems.join(errors));
        } else if(raw!=null) data.failed("listener",raw,BlockSavedItems.notMap(raw));
        chosen.put("tick",new LongTag(tick));
        state.put("selector",new CompoundTag(chosen));
        state.put("event_delay",new IntTag(delay));
        result.put("listener",new CompoundTag(state));
    }

    private static Tag vibration(Tag value) {
        if(!(value instanceof CompoundTag map) || !(map.children().get("game_event") instanceof StringTag event)) return null;
        var id=parseId(event.value());
        if(id.error()!=null || (!id.id().startsWith("minecraft:") || !EVENTS.contains(id.id().substring(10)))) return null;
        Number n=number(map.children().get("distance"));
        if(n==null || !(n.floatValue()>=0 && Float.isFinite(n.floatValue()))) return null;
        List<Tag> position=elements(map.children().get("pos"));
        if(position==null || position.size()!=3) return null;
        var coords=new ArrayList<Tag>();
        for(Tag axis:position) {
            Number v=number(BlockSavedText.unwrap(axis));
            if(v==null) return null;
            coords.add(new DoubleTag(v.doubleValue()));
        }
        var out=new HashMap<String,Tag>();
        out.put("game_event",new StringTag(id.id()));
        out.put("distance",new FloatTag(n.floatValue()));
        out.put("pos",new ListTag(6,coords));
        for(String key:List.of("source","projectile_owner")) if(map.children().containsKey(key)) {
            Reader uuid=new Reader(map.children());
            int[] bits=uuid.vector(key,4);
            if(bits!=null && uuid.problems.isEmpty()) out.put(key,new IntArrayTag(bits));
        }
        return new CompoundTag(out);
    }

    static void catalyst(Map<String,Tag> result,Reader reader) {
        Tag raw=reader.tags.get("cursors");
        var kept=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        if(raw!=null) {
            List<Tag> entries=elements(raw);
            if(entries==null) reader.failed("cursors",raw,"Not a list: "+print(raw));
            else {
                for(Tag entry:entries) {
                    if(kept.size()==32) break;
                    var found=cursor(BlockSavedText.unwrap(entry));
                    if(found.error()!=null) errors.add(found.error());
                    if(found.value()!=null) kept.add(found.value());
                }
                if(entries.size()>32)
                    reader.failed("cursors",raw,"List is too long: "+entries.size()+", expected range [0-32]");
                else if(!errors.isEmpty()) reader.failed("cursors",raw,BlockSavedItems.join(errors));
            }
        }
        result.put("cursors",new ListTag(kept.isEmpty()?0:10,kept));
    }

    private static BlockSavedItems.Decoded cursor(Tag raw) {
        if(!(raw instanceof CompoundTag map)) return new BlockSavedItems.Decoded(null,BlockSavedItems.notMap(raw));
        var reader=new Reader(map.children());
        if(!map.children().containsKey("pos")) reader.problems.add(missing(map,"pos"));
        int[] pos=reader.vector("pos",3);
        var result=new HashMap<String,Tag>();
        if(pos!=null) result.put("pos",new IntArrayTag(pos));
        for(var field:List.of(new Range("charge",1000,0),new Range("decay_delay",1,1),
                new Range("update_delay",Integer.MAX_VALUE,0))) {
            Tag value=map.children().get(field.name);
            if(value==null) continue;
            Number n=number(value);
            if(n==null) reader.problems.add("Not a number");
            else if(n.intValue()<0 || n.intValue()>field.max)
                reader.problems.add("Value "+n.intValue()+" outside of range [0:"+field.max+"]");
            else if(n.intValue()!=field.fallback) result.put(field.name,new IntTag(n.intValue()));
        }
        if(map.children().get("facings") instanceof ListTag facings) {
            var names=new HashSet<String>();
            boolean known=true;
            for(Tag direction:facings.elements()) {
                if(direction instanceof StringTag s && DIRECTIONS.contains(s.value())) names.add(s.value());
                else { known=false;break; }
            }
            if(known) {
                List<Tag> sorted=DIRECTIONS.stream().filter(names::contains).map(s -> (Tag)new StringTag(s)).toList();
                result.put("facings",new ListTag(sorted.isEmpty()?0:8,sorted));
            }
        }
        return new BlockSavedItems.Decoded(pos==null?null:new CompoundTag(result),childErrors(reader.problems));
    }

    private record Range(String name,int max,int fallback) {}
}
