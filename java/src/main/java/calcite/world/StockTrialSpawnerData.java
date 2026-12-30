package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Exact passive stock trial_spawner registry from registry/providers.calx.
 * Named holders only, never a live spawner or selected-pack loader. */
final class StockTrialSpawnerData {
    static final String REGISTRY="minecraft:trial_spawner", PREFIX="trial_spawner/";
    private static final String SHA="312a1d6fa7b0542198a545b4746ab930902ab6f55c81e11bac38d07d4f9e3461";
    private static final String LOOT="minecraft:spawners/trial_chamber/";
    private static final Set<String> FIELDS=Set.of("spawn_range","total_mobs","simultaneous_mobs",
            "total_mobs_added_per_player","simultaneous_mobs_added_per_player","ticks_between_spawn",
            "spawn_potentials","loot_tables_to_eject","items_to_drop_when_ominous");
    record Spawn(CompoundTag data,int weight) {}
    record Loot(String id,int weight) {}
    record Row(CompoundTag body,int spawnRange,float totalMobs,float simultaneousMobs,
               float totalAdded,float simultaneousAdded,int ticksBetweenSpawn,
               List<Spawn> spawns,List<Loot> loot,String ominousItems) {
        Row {spawns=List.copyOf(spawns);loot=List.copyOf(loot);}
    }
    private final Map<String,Row> rows;
    private final byte[] nativeRegistry;
    private StockTrialSpawnerData(Map<String,Row> rows,byte[] registry){
        this.rows=Collections.unmodifiableMap(new LinkedHashMap<>(rows));
        nativeRegistry=registry;
    }
    Map<String,Row> rows(){return rows;}
    byte[] nativeRegistry(){return nativeRegistry.clone();}
    private static final class Pinned {
        // The detached template/save codec has no archive parameter. The
        // same exact native digest binds its bundled stock fallback.
        static final StockTrialSpawnerData INSTANCE=readPinned();
    }
    static StockTrialSpawnerData stock(){return Pinned.INSTANCE;}
    private static StockTrialSpawnerData readPinned(){
        try(var source=StockTrialSpawnerData.class.getResourceAsStream("stock-trial-spawners-26.4.1.tsv")){
            if(source==null)throw new IOException("missing stock trial spawner source");
            var rows=new TreeMap<String,Object>();
            try(var in=new BufferedReader(new InputStreamReader(source,StandardCharsets.UTF_8))){
                for(String s;(s=in.readLine())!=null;){
                    if(s.startsWith("#"))continue;
                    String[] parts=s.split("\t",-1);
                    if(parts.length!=2||rows.put(parts[0],JsonReader.parseDocument(parts[1]))!=null)
                        throw new IOException("invalid stock trial spawner source row");
                }
            }
            return load(rows);
        }catch(IOException|IllegalArgumentException bad){throw new ExceptionInInitializerError(bad);}
    }

    static StockTrialSpawnerData load(Map<String,?> source)throws IOException{
        var rows=new TreeMap<String,Row>();
        for(var e:source.entrySet()){
            require(e.getKey().startsWith("minecraft:trial_chamber/"),"stock trial holder");
            rows.put(e.getKey(),decode(e.getValue()));
        }
        var w=new PacketWriter();
        w.string("minecraft",16).string("trial_spawner",64).bool(false).varInt(rows.size());
        for(String id:rows.keySet())w.string("minecraft",16).string(id.substring(10),256).varInt(0);
        w.varInt(0).varInt(rows.size());
        for(var row:rows.values())w.byteArray(NbtCodec.writeNetwork(row.body()),1<<20);
        byte[] registry=w.varInt(0).toByteArray(); // no alternate full entries
        require(rows.size()==28&&SHA.equals(sha(registry)),"native stock trial registry "+registry.length+"/"+sha(registry));
        return new StockTrialSpawnerData(rows,registry);
    }

    private static Row decode(Object value)throws IOException{
        var map=fields(value,FIELDS);
        var out=new HashMap<String,Tag>();
        int range=integer(map,"spawn_range",4,1,128,out);
        float total=count(map,"total_mobs",6,out),simultaneous=count(map,"simultaneous_mobs",2,out),
                added=count(map,"total_mobs_added_per_player",2,out),simAdded=count(map,"simultaneous_mobs_added_per_player",1,out);
        int ticks=integer(map,"ticks_between_spawn",40,0,Integer.MAX_VALUE,out);
        var spawns=new ArrayList<Spawn>();
        if(map.containsKey("spawn_potentials")){
            var raw=new ArrayList<Tag>();
            for(Object entry:list(map.get("spawn_potentials"))){
                var pair=fields(entry,Set.of("data","weight"));
                int weight=weight(pair);
                var spawn=fields(pair.get("data"),Set.of("entity","equipment"));
                var entity=fields(spawn.get("entity"),Set.of("id","IsBaby","Size"));
                var body=new HashMap<String,Tag>();
                var entityTag=new HashMap<String,Tag>();
                entityTag.put("id",new StringTag(id(entity.get("id"))));
                for(String key:List.of("IsBaby","Size"))if(entity.containsKey(key))
                    entityTag.put(key,smallInteger(entity.get(key),0,Byte.MAX_VALUE));
                body.put("entity",new CompoundTag(entityTag));
                if(spawn.containsKey("equipment")){
                    var equipment=fields(spawn.get("equipment"),Set.of("loot_table","slot_drop_chances"));
                    var data=new HashMap<String,Tag>();
                    data.put("loot_table",new StringTag(id(equipment.get("loot_table"))));
                    if(equipment.containsKey("slot_drop_chances"))
                        data.put("slot_drop_chances",smallInteger(equipment.get("slot_drop_chances"),0,0));
                    body.put("equipment",new CompoundTag(data));
                }
                var tag=new CompoundTag(body);
                spawns.add(new Spawn(tag,weight));raw.add(weighted(tag,weight));
            }
            out.put("spawn_potentials",new ListTag(10,raw));
        }
        var loot=new ArrayList<Loot>();
        if(map.containsKey("loot_tables_to_eject")){
            var raw=new ArrayList<Tag>();
            for(Object entry:list(map.get("loot_tables_to_eject"))){
                var pair=fields(entry,Set.of("data","weight"));
                int weight=weight(pair);String id=id(pair.get("data"));
                loot.add(new Loot(id,weight));raw.add(weighted(new StringTag(id),weight));
            }
            out.put("loot_tables_to_eject",new ListTag(10,raw));
        }else{loot.add(new Loot(LOOT+"consumables",1));loot.add(new Loot(LOOT+"key",1));}
        String ominous=LOOT+"items_to_drop_when_ominous";
        if(map.containsKey("items_to_drop_when_ominous")){
            ominous=id(map.get("items_to_drop_when_ominous"));out.put("items_to_drop_when_ominous",new StringTag(ominous));
        }
        return new Row(new CompoundTag(out),range,total,simultaneous,added,simAdded,ticks,spawns,loot,ominous);
    }
    private static int integer(Map<?,?> map,String key,int fallback,int min,int max,Map<String,Tag> out)throws IOException{
        if(!map.containsKey(key))return fallback;
        int n=integer(map.get(key),min,max);if(n!=fallback)out.put(key,new IntTag(n));return n;
    }
    private static int integer(Object value,int min,int max)throws IOException{
        double n=number(value);
        require(n==Math.floor(n)&&n>=min&&n<=max,"stock trial integer");return (int)n;
    }
    private static ByteTag smallInteger(Object value,int min,int max)throws IOException{return new ByteTag((byte)integer(value,min,max));}
    private static int weight(Map<?,?> pair)throws IOException{return integer(pair.get("weight"),0,Integer.MAX_VALUE);}
    private static float count(Map<?,?> map,String key,float fallback,Map<String,Tag> out)throws IOException{
        if(!map.containsKey(key))return fallback;
        float n=(float)number(map.get(key));require(Float.isFinite(n)&&n>=0,"stock trial count");
        if(n!=fallback)out.put(key,new FloatTag(n));return n;
    }
    private static double number(Object value)throws IOException{
        if(!(value instanceof JsonReader.NumberToken n))throw new IOException("stock trial number");
        try{return Double.parseDouble(n.text());}catch(NumberFormatException bad){throw new IOException("stock trial number",bad);}
    }
    private static String id(Object value)throws IOException{
        if(!(value instanceof String s)||!s.startsWith("minecraft:"))throw new IOException("stock trial resource");
        return s;
    }
    private static List<?> list(Object value)throws IOException{
        if(!(value instanceof List<?> list)||list.isEmpty()||list.size()>8)throw new IOException("stock trial weighted list");
        return list;
    }
    private static Map<?,?> fields(Object value,Set<String> allowed)throws IOException{
        if(!(value instanceof Map<?,?> map)||!allowed.containsAll(map.keySet()))throw new IOException("unexpected stock trial fields");
        return map;
    }
    private static CompoundTag weighted(Tag data,int weight){
        var row=new HashMap<String,Tag>();row.put("data",data);row.put("weight",new IntTag(weight));return new CompoundTag(row);
    }
    private static String sha(byte[] data){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void require(boolean ok,String issue)throws IOException{if(!ok)throw new IOException(issue);}
}
