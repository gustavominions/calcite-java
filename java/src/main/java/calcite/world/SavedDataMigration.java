package calcite.world;

// SavedDataType version boundaries and transforms from pinned Calcite datafix/saved.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SavedDataMigration {
    private static final Map<String,Integer> LAST_FIX=Map.of("raids",4309,"forced_chunks",4309,
            "random_sequences",3565,"world_border",4657,"map_index",1925,"world_gen_settings",4541,
            "map_data",4292,"custom_boss_events",4292,"scoreboard",5125);
    private static final Set<String> PLAIN_KINDS=Set.of("command_storage", "ender_dragon_fight", "game_rules",
            "scheduled_events", "stopwatches", "wandering_trader", "weather", "world_clocks");
    private static final Set<String> PLAIN_PATHS=Set.of("custom_boss_events", "ender_dragon_fight", "game_rules",
            "raids", "random_sequences", "scheduled_events", "scoreboard", "stopwatches", "wandering_trader",
            "weather", "world_border", "world_clocks", "world_gen_settings");
    private static final List<String> RAID_FIELDS=List.of(
            "Id","id","Started","started","Active","active","TicksActive","ticks_active",
            "BadOmenLevel","raid_omen_level","GroupsSpawned","groups_spawned","PreRaidTicks","cooldown_ticks",
            "PostRaidTicks","post_raid_ticks","TotalHealth","total_health","NumGroups","group_count",
            "Status","status","HeroesOfTheVillage","heroes_of_the_village");

    private SavedDataMigration() {}

    public record Result(CompoundTag data,List<String> warnings) {
        public Result { warnings=List.copyOf(warnings); }
    }

    public static int version(CompoundTag root) {
        return ChunkSidecarNbt.version(root,1343);
    }

    public static boolean supports(String kind) {
        return LAST_FIX.containsKey(kind) || PLAIN_KINDS.contains(kind);
    }

    /** Selects the saved-data fixer for a namespaced storage path. A null result has no stock fixer. */
    public static String kind(String namespace,String path) {
        if (path.equals("command_storage")) return "command_storage";
        if (!namespace.equals("minecraft")) return null;
        if (path.equals("chunk_tickets")) return "forced_chunks";
        if (path.equals("maps/last_id")) return "map_index";
        if (path.startsWith("maps/")) return "map_data";
        return PLAIN_PATHS.contains(path) ? path : null;
    }

    public static Result upgrade(String kind,CompoundTag root,int version,int to) {
        if(!supports(kind)) throw new UnsupportedOperationException("historical saved-data migration "+kind);
        // These types have no saved-data fixes. Their payload and version are preserved.
        if (PLAIN_KINDS.contains(kind)) return new Result(root,List.of());
        int from=Math.max(1343,version);
        if(version>=to||from>=LAST_FIX.get(kind)) return new Result(root,List.of());
        if(kind.equals("map_data")) return new Result(SavedMapMigration.upgrade(root,from,to),List.of());
        if(kind.equals("custom_boss_events")) return new Result(SavedBossEventsMigration.upgrade(root,from,to),List.of());
        if(kind.equals("scoreboard")) return new Result(HistoricalScoreboard.upgrade(root,from,to),List.of());
        if(kind.equals("map_index")) return to >= 1925
                ? new Result(new CompoundTag(Map.of("data",root)),List.of()) : new Result(root,List.of());

        Tag data=root.children().get("data");
        if(data==null) return new Result(root,List.of());
        var warnings=new ArrayList<String>();
        Tag updated=data;
        if(kind.equals("random_sequences")&&applies(3565,from,to)) {
            updated=new CompoundTag(Map.of("sequences",data));
        } else if(data instanceof CompoundTag body) {
            var fields=copy(body);
            switch(kind) {
                case "world_gen_settings" -> {
                    updated = HistoricalWorldgenSettings.upgrade(body, Math.max(2551,from), Math.min(4541,to));
                    return withData(root, updated, warnings);
                }
                case "raids" -> {
                    if(applies(2514,from,to)&&fields.containsKey("Raids")) {
                        var raids=fields.remove("Raids");
                        fields.put("Raids",mapList(raids,t->raidHeroes(t,warnings)));
                    }
                    if(applies(4309,from,to)) {
                        var raids=fields.remove("Raids");
                        if(raids!=null) fields.put("raids",mapList(raids,SavedDataMigration::raid));
                        rename(fields,"Tick","tick");
                        rename(fields,"NextAvailableID","next_id");
                    }
                }
                case "forced_chunks" -> {
                    if(applies(4297,from,to)) {
                        var forced=fields.remove("Forced");
                        if(forced!=null) fields.put("tickets",forcedTickets(forced));
                    }
                    if(applies(4309,from,to)&&fields.containsKey("tickets")) {
                        var tickets=fields.remove("tickets");
                        fields.put("tickets",mapList(tickets,SavedDataMigration::ticketPosition));
                    }
                }
                case "world_border" -> {
                    if(applies(4657,from,to)&&fields.containsKey("warning_time"))
                        fields.put("warning_time",new IntTag(number(fields.get("warning_time"),15).intValue()*20));
                }
                default -> { }
            }
            updated=new CompoundTag(fields);
        }
        var outer=copy(root);
        outer.remove("data");
        outer.put("data",updated);
        return new Result(new CompoundTag(outer),warnings);
    }

    private static Result withData(CompoundTag root, Tag data, List<String> warnings) {
        var outer=copy(root);
        outer.put("data",data);
        return new Result(new CompoundTag(outer),warnings);
    }

    private static boolean applies(int step,int from,int to) { return step>from&&step<=to; }

    private static HashMap<String,Tag> copy(CompoundTag tag) {
        var out=new HashMap<String,Tag>();
        tag.children().forEach(out::put);
        return out;
    }

    private static void rename(Map<String,Tag> map,String source,String target) {
        var value=map.remove(source);
        if(value!=null) map.put(target,value);
    }

    private static Number number(Tag value,Number fallback) {
        var number=ChunkSidecarNbt.number(value);
        return number==null?fallback:number;
    }

    private static ListTag mapList(Tag tag,java.util.function.UnaryOperator<Tag> fn) {
        var items=ChunkSidecarNbt.elements(tag);
        return ChunkSidecarNbt.mixedList(items==null?List.of():items.stream().map(fn).toList());
    }

    private static ListTag forcedTickets(Tag tag) {
        var longs=ChunkSidecarNbt.elements(tag);
        if(longs==null) return new ListTag(0,List.of());
        var tickets=new ArrayList<Tag>(longs.size());
        for(Tag item:longs) {
            Number packed=ChunkSidecarNbt.number(item);
            if(packed==null) return new ListTag(0,List.of());
            var ticket=new HashMap<String,Tag>();
            ticket.put("type",new StringTag("minecraft:forced"));
            ticket.put("level",new IntTag(31));
            ticket.put("ticks_left",new LongTag(0));
            ticket.put("chunk_pos",new LongTag(packed.longValue()));
            tickets.add(new CompoundTag(ticket));
        }
        return ChunkSidecarNbt.mixedList(tickets);
    }

    private static Tag ticketPosition(Tag tag) {
        if(!(tag instanceof CompoundTag ticket)||!ticket.children().containsKey("chunk_pos")) return tag;
        var fields=copy(ticket);
        long packed=number(fields.get("chunk_pos"),0L).longValue();
        fields.put("chunk_pos",new IntArrayTag(new int[]{(int)packed,(int)(packed>>32)}));
        return new CompoundTag(fields);
    }

    private static Tag raid(Tag tag) {
        if(!(tag instanceof CompoundTag raid)) return tag;
        var fields=copy(raid);
        var x=ChunkSidecarNbt.number(fields.get("CX"));
        var y=ChunkSidecarNbt.number(fields.get("CY"));
        var z=ChunkSidecarNbt.number(fields.get("CZ"));
        if(x!=null&&y!=null&&z!=null) {
            fields.remove("CX");
            fields.remove("CY");
            fields.remove("CZ");
            fields.put("center",new IntArrayTag(new int[]{x.intValue(),y.intValue(),z.intValue()}));
        }
        for(int i=0;i<RAID_FIELDS.size();i+=2) rename(fields,RAID_FIELDS.get(i),RAID_FIELDS.get(i+1));
        return new CompoundTag(fields);
    }

    private static Tag raidHeroes(Tag tag,List<String> warnings) {
        if(!(tag instanceof CompoundTag raid)||!raid.children().containsKey("HeroesOfTheVillage")) return tag;
        var fields=copy(raid);
        var heroes=fields.remove("HeroesOfTheVillage");
        fields.put("HeroesOfTheVillage",mapList(heroes,hero->{
            if(hero instanceof CompoundTag h) {
                long most=number(h.children().get("UUIDMost"),0L).longValue();
                long least=number(h.children().get("UUIDLeast"),0L).longValue();
                if(most!=0&&least!=0)
                    return new IntArrayTag(new int[]{(int)(most>>32),(int)most,(int)(least>>32),(int)least});
            }
            warnings.add("HeroesOfTheVillage contained invalid UUIDs.");
            return hero;
        }));
        return new CompoundTag(fields);
    }
}
