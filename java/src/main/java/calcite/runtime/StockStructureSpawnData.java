package calcite.runtime;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;

import java.io.IOException;
import java.util.*;

/** Passive native calcite:structure_spawns source, from the same held stock
 * archive as StockSpawnSettings. No new spawn kind, tag or world admission. */
final class StockStructureSpawnData {
    static final String PREFIX="data/minecraft/worldgen/structure/";
    static final String CAT_TAG="data/minecraft/tags/worldgen/structure/cats_spawn_in.json";
    record Spawn(StockSpawnSettings.Entry entry,Tag authoredCount) {}
    record Group(boolean piece,List<Spawn> spawns) {
        Group{spawns=List.copyOf(spawns);}
    }
    record Row(boolean adapted,boolean cats,Map<String,Group> groups) {
        Row{groups=Collections.unmodifiableMap(new LinkedHashMap<>(groups));}
    }
    private final Map<String,Row> rows;
    private final Map<String,Map<String,StockSpawnSettings.SpawnOverride>> active;

    private StockStructureSpawnData(Map<String,Row> sorted){
        rows=Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
        active=activeRows();
    }
    Map<String,Row> rows(){return rows;}

    /** Same runtime view as before: only nonempty category maps are used.
     * A present empty spawn list inside a category still suppresses biome
     * spawns; an empty category map does not. Cat membership stays passive. */
    Map<String,Map<String,StockSpawnSettings.SpawnOverride>> overrides(){return active;}
    private Map<String,Map<String,StockSpawnSettings.SpawnOverride>> activeRows(){
        var active=new HashMap<String,Map<String,StockSpawnSettings.SpawnOverride>>();
        rows.forEach((id,row)->{
            if(row.groups().isEmpty())return;
            var groups=new LinkedHashMap<String,StockSpawnSettings.SpawnOverride>();
            row.groups().forEach((name,group)->groups.put(name,new StockSpawnSettings.SpawnOverride(
                    group.piece(),!group.piece()&&row.adapted()?12:0,
                    group.spawns().stream().map(Spawn::entry).toList())));
            active.put(id,Map.copyOf(groups));
        });
        return Map.copyOf(active);
    }

    /** Native D1766 write_registry for this existing non-synchronized
     * reloadable registry only. It is not a new registry published on the wire. */
    byte[] nativeRegistryBytes()throws IOException{
        var w=new PacketWriter();
        w.string("calcite",16).string("structure_spawns",64).bool(false).varInt(rows.size());
        for(String id:rows.keySet())w.string("minecraft",16).string(id.substring(10),256).varInt(0);
        w.varInt(0).varInt(rows.size()); // no tags on this registry
        for(var row:rows.values())w.byteArray(nativeRowBytes(row),1<<20);
        return w.varInt(0).toByteArray(); // no alternate full entries
    }

    static byte[] nativeRowBytes(Row row)throws IOException{return NbtCodec.writeNetwork(tag(row));}
    private static CompoundTag tag(Row row){
        var by=new HashMap<String,Tag>();
        row.groups().forEach((category,group)->{
            var one=new HashMap<String,Tag>();
            one.put("piece",flag(group.piece()));
            var entries=new ArrayList<Tag>();
            for(var spawn:group.spawns()){
                var s=new HashMap<String,Tag>();
                s.put("type",new StringTag(spawn.entry().type()));
                s.put("count",spawn.authoredCount());
                s.put("weight",new IntTag(spawn.entry().weight()));
                entries.add(new CompoundTag(s));
            }
            one.put("spawns",new ListTag(entries.isEmpty()?0:10,entries));
            by.put(category,new CompoundTag(one));
        });
        var result=new HashMap<String,Tag>();
        result.put("adapted",flag(row.adapted()));
        result.put("overrides",new CompoundTag(by));
        result.put("cats",flag(row.cats()));
        return new CompoundTag(result);
    }
    private static ByteTag flag(boolean set){return new ByteTag((byte)(set?1:0));}

    // Only the previously admitted numeric stock count forms are projected.
    // Preserve the native JsonOps smallest exact integer and HashMap order.
    private static Tag count(Object input)throws IOException{
        if(input instanceof JsonReader.NumberToken n){
            try{
                int v=Integer.parseInt(n.text());
                if(v>=Byte.MIN_VALUE&&v<=Byte.MAX_VALUE)return new ByteTag((byte)v);
                if(v>=Short.MIN_VALUE&&v<=Short.MAX_VALUE)return new ShortTag((short)v);
                return new IntTag(v);
            }catch(NumberFormatException bad){throw new IOException("invalid stock structure count",bad);}
        }
        if(input instanceof Map<?,?> map){
            var out=new HashMap<String,Tag>();
            for(var e:map.entrySet()){
                if(!(e.getKey() instanceof String key))throw new IOException("invalid structure count key");
                if(key.equals("type")&&e.getValue() instanceof String type)out.put(key,new StringTag(type));
                else if(Set.of("min_inclusive","max_inclusive","value").contains(key)&&e.getValue() instanceof JsonReader.NumberToken)
                    out.put(key,count(e.getValue()));
                else throw new IOException("invalid stock structure count field");
            }
            return new CompoundTag(out);
        }
        throw new IOException("missing stock structure count");
    }

    static final class Builder{
        private final Map<String,Row> found=new TreeMap<>();
        private Set<String> cats;
        void cats(Object json)throws IOException{
            if(cats!=null||!(json instanceof Map<?,?> map)||!(map.get("values") instanceof List<?> values))
                throw new IOException("invalid verified stock cats structure tag");
            var names=new HashSet<String>();
            for(var value:values){
                if(!(value instanceof String name)||!name.startsWith("minecraft:")||!names.add(name))
                    throw new IOException("invalid verified stock cats structure holder");
            }
            cats=Set.copyOf(names);
        }
        void add(String file,Object json)throws IOException{
            if(!(json instanceof Map<?,?> map)||!(map.get("spawn_overrides") instanceof Map<?,?> overrides))
                throw new IOException("invalid verified stock structure spawn source "+file);
            String id="minecraft:"+file.substring(PREFIX.length(),file.length()-5);
            boolean adapted=map.get("terrain_adaptation") instanceof String mode&&!mode.equals("none");
            var groups=new LinkedHashMap<String,Group>();
            for(var group:overrides.entrySet()){
                if(!(group.getKey() instanceof String category)||!(group.getValue() instanceof Map<?,?> rule)
                        ||!(rule.get("spawns") instanceof List<?> entries))
                    throw new IOException("invalid structure spawn override");
                var spawns=new ArrayList<Spawn>();
                for(var input:entries){
                    if(!(input instanceof Map<?,?> row)||!(row.get("type") instanceof String type))
                        throw new IOException("invalid stock structure spawn");
                    // This exact old typed decoder still decides which count
                    // providers/weights are supported by the existing owner.
                    var entry=StockSpawnSettings.spawner(type,row);
                    spawns.add(new Spawn(entry,count(row.get("count"))));
                }
                groups.put(category,new Group("piece".equals(rule.get("bounding_box")),spawns));
            }
            if(found.put(id,new Row(adapted,false,groups))!=null)
                throw new IOException("duplicate verified stock structure "+id);
        }
        StockStructureSpawnData freeze()throws IOException{
            if(cats==null||found.isEmpty()||!found.keySet().containsAll(cats))
                throw new IOException("missing verified stock structure spawn registry inputs");
            var bound=new LinkedHashMap<String,Row>();
            found.forEach((id,row)->bound.put(id,new Row(row.adapted(),cats.contains(id),row.groups())));
            return new StockStructureSpawnData(bound);
        }
    }
}
