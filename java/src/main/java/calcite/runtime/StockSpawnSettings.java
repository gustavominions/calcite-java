package calcite.runtime;

import calcite.world.VerifiedVanillaBundle;
import calcite.data.JsonReader;
import calcite.world.StockClimateNoise;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Biome spawn weights from the pinned server data pack. */
public final class StockSpawnSettings {
    public record Entry(String type,int weight,int min,int max,boolean uniform) {
        public Entry(String type,int weight,int min,int max){this(type,weight,min,max,min!=max);}
        int sample(java.util.random.RandomGenerator random){return uniform?min+random.nextInt(max-min+1):min;}
        boolean same(Entry other){return type.equals(other.type)&&min==other.min&&max==other.max&&uniform==other.uniform;}
    }
    // NetherFortressStructure.FORTRESS_ENEMIES, independent of its piece override.
    static final List<Entry> FORTRESS_ENEMIES=List.of(new Entry("minecraft:blaze",10,2,3),
            new Entry("minecraft:zombified_piglin",5,4,4),new Entry("minecraft:wither_skeleton",8,5,5),
            new Entry("minecraft:skeleton",2,5,5),new Entry("minecraft:magma_cube",3,4,4));
    record SpawnOverride(boolean piece,int padding,List<Entry> entries) {}
    record SpawnCost(double charge,double budget) {}
    record MonsterLight(int blockLimit,int min,int max,float ambient) {
        MonsterLight {
            if(blockLimit<0||blockLimit>15||min<0||max<min||max>15||!Float.isFinite(ambient)||ambient<0||ambient>1)throw new IllegalArgumentException("invalid spawn light");
        }
        int sample(java.util.random.RandomGenerator random){return min==max?min:min+random.nextInt(max-min+1);}
    }
    private record Climate(boolean precipitation,float temperature,boolean frozen) {}
    private final Map<String,Map<String,List<Entry>>> biomes;
    private final Map<String,String> categories;
    private final Set<String> explicitGenerationProbability;
    // Only verified stock scalar biome overrides are admitted by the normal
    // generation owner. The managed negative-only admission keeps its
    // previous default-only predicate, and dimension modifiers stay fenced.
    private final Map<String,Float> stockBiomeGenerationProbability;
    private final Map<String,Climate> climates;
    private final Map<String,MonsterLight> dimensionLights;
    private final Map<String,Map<String,SpawnCost>> costs;
    private final Map<String,Map<String,SpawnOverride>> structures;
    private StockSpawnSettings(Map<String,Map<String,List<Entry>>> biomes,Map<String,String> categories,Map<String,Climate> climates,Map<String,Map<String,SpawnOverride>> structures,Map<String,Map<String,SpawnCost>> costs,Map<String,MonsterLight> dimensionLights,Set<String> explicitGenerationProbability,Map<String,Float> stockBiomeGenerationProbability){
        this.explicitGenerationProbability=Set.copyOf(explicitGenerationProbability);this.stockBiomeGenerationProbability=Map.copyOf(stockBiomeGenerationProbability);this.biomes=Map.copyOf(biomes);this.categories=Map.copyOf(categories);this.climates=Map.copyOf(climates);this.structures=Map.copyOf(structures);this.costs=Map.copyOf(costs);this.dimensionLights=Map.copyOf(dimensionLights);
    }
    public static StockSpawnSettings load(Path bundle)throws IOException{
        return load(VerifiedVanillaBundle.open(bundle));
    }

    public static StockSpawnSettings load(VerifiedVanillaBundle bundle)throws IOException{
        var biomes=new HashMap<String,Map<String,List<Entry>>>();var categories=new HashMap<String,String>();
        var climates=new HashMap<String,Climate>();
        var structures=new HashMap<String,Map<String,SpawnOverride>>();
        var costs=new HashMap<String,Map<String,SpawnCost>>();
        var dimensionLights=new HashMap<String,MonsterLight>();
        var explicitGenerationProbability=new HashSet<String>();
        var stockBiomeGenerationProbability=new HashMap<String,Float>();
        String prefix="data/minecraft/worldgen/biome/";
        try(var zip=bundle.serverEntries()){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                String name=e.getName();
                String dimensionPrefix="data/minecraft/dimension_type/";
                if(name.startsWith(dimensionPrefix)&&name.endsWith(".json")){
                    byte[] bytes=zip.readNBytes((1<<20)+1);
                    if(bytes.length>1<<20)throw new IOException("dimension type exceeds limit");
                    Object root=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));
                    if(!(root instanceof Map<?,?> map))throw new IOException("invalid dimension type "+name);
                    var test=map.get("monster_spawn_light_level");int min,max;
                    if(test instanceof Map<?,?> range){
                        if(!"minecraft:uniform".equals(range.get("type")))throw new IOException("unsupported spawn light provider "+name);
                        min=number(range.get("min_inclusive"));max=number(range.get("max_inclusive"));
                    }else min=max=number(test);
                    if(map.get("attributes") instanceof Map<?,?> attrs&&attrs.containsKey("minecraft:gameplay/creature_world_gen_spawn_probability"))
                        explicitGenerationProbability.add("dimension:minecraft:"+name.substring(dimensionPrefix.length(),name.length()-5));
                    dimensionLights.put("minecraft:"+name.substring(dimensionPrefix.length(),name.length()-5),
                            new MonsterLight(number(map.get("monster_spawn_block_light_limit")),min,max,(float)decimal(map.get("ambient_light"))));
                    continue;
                }
                String structurePrefix="data/minecraft/worldgen/structure/";
                if(name.startsWith(structurePrefix)&&name.endsWith(".json")){
                    byte[] bytes=zip.readNBytes((1<<20)+1);
                    if(bytes.length>1<<20)throw new IOException("structure data exceeds limit");
                    Object root=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));
                    if(root instanceof Map<?,?> map && map.get("spawn_overrides") instanceof Map<?,?> overrides && !overrides.isEmpty()){
                        var groups=new LinkedHashMap<String,SpawnOverride>();
                        for(var group:overrides.entrySet()){
                            if(!(group.getKey() instanceof String category)||!(group.getValue() instanceof Map<?,?> rule)
                                    ||!(rule.get("spawns") instanceof List<?> rows))throw new IOException("invalid structure spawn override");
                            var entries=new ArrayList<Entry>();
                            for(var row:rows){
                                if(!(row instanceof Map<?,?> m)||!(m.get("type") instanceof String type))throw new IOException("invalid structure spawn");
                                entries.add(spawner(type,m));
                            }
                            boolean piece="piece".equals(rule.get("bounding_box"));
                            boolean adapted=map.get("terrain_adaptation") instanceof String mode&&!mode.equals("none");
                            groups.put(category,new SpawnOverride(piece,!piece&&adapted?12:0,List.copyOf(entries)));
                        }
                        structures.put("minecraft:"+name.substring(structurePrefix.length(),name.length()-5),Map.copyOf(groups));
                    }
                    continue;
                }
                if(!name.startsWith(prefix)||!name.endsWith(".json"))continue;
                byte[] bytes=zip.readNBytes((1<<20)+1);if(bytes.length>1<<20)throw new IOException("biome data exceeds limit");
                try{
                    Object root=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));
                    if(!(root instanceof Map<?,?> map))
                        throw new IOException("invalid biome "+name);
                    Object raw=map.containsKey("spawns_by_category")?map.get("spawns_by_category"):map.get("spawners");
                    if(map.get("attributes") instanceof Map<?,?> attributes
                            && attributes.get("minecraft:gameplay/natural_mob_spawns") instanceof Map<?,?> attribute
                            && attribute.get("argument") instanceof Map<?,?> argument) {
                        if(raw==null)raw=argument.get("spawns_by_category");
                        if(argument.get("spawn_costs") instanceof Map<?,?> rawCosts){
                            var biomeCosts=new HashMap<String,SpawnCost>();
                            for(var entry:rawCosts.entrySet()){
                                if(!(entry.getKey() instanceof String type)||!(entry.getValue() instanceof Map<?,?> cost))
                                    throw new IOException("invalid biome spawn cost "+name);
                                double charge=decimal(cost.get("charge")),budget=decimal(cost.get("energy_budget"));
                                if(!Double.isFinite(charge)||!Double.isFinite(budget)||charge<0||budget<0)
                                    throw new IOException("invalid biome spawn cost "+name);
                                biomeCosts.put(type,new SpawnCost(charge,budget));
                            }
                            costs.put("minecraft:"+name.substring(prefix.length(),name.length()-5),Map.copyOf(biomeCosts));
                        }
                    }
                    if(!(raw instanceof Map<?,?> spawners))
                        throw new IOException("missing biome spawners "+name);
                    var groups=new HashMap<String,List<Entry>>();
                    for(var group:spawners.entrySet()){
                        if(!(group.getKey() instanceof String category)||!(group.getValue() instanceof List<?> rows))continue;
                        var list=new ArrayList<Entry>();
                        for(var row:rows){
                            if(!(row instanceof Map<?,?> m)||!(m.get("type") instanceof String type))throw new IOException("invalid spawn entry");
                            list.add(spawner(type,m));categories.putIfAbsent(type,category);
                        }
                        groups.put(category,List.copyOf(list));
                    }
                    String biome="minecraft:"+name.substring(prefix.length(),name.length()-5);
                    if(map.get("attributes") instanceof Map<?,?> attrs&&attrs.containsKey("minecraft:gameplay/creature_world_gen_spawn_probability")){
                        explicitGenerationProbability.add(biome);
                        // The pinned stock biome rows are static scalar
                        // overrides. Preserve FloatModifier's native f32
                        // sanitization, not double threshold arithmetic.
                        Object rawChance=attrs.get("minecraft:gameplay/creature_world_gen_spawn_probability");
                        if(rawChance instanceof JsonReader.NumberToken number){
                            float chance=Float.parseFloat(number.text());
                            if(Float.isFinite(chance))stockBiomeGenerationProbability.put(biome,Math.max(0f,Math.min(chance,.9999999f)));
                        }
                    }
                    biomes.put(biome,Map.copyOf(groups));
                    if(!(map.get("has_precipitation") instanceof Boolean precipitation)
                            || !(map.get("temperature") instanceof JsonReader.NumberToken temperature))
                        throw new IOException("missing biome climate "+name);
                    climates.put(biome,new Climate(precipitation,Float.parseFloat(temperature.text()),
                            "frozen".equals(map.get("temperature_modifier"))));
                }catch(IllegalArgumentException failure){throw new IOException("invalid biome spawn settings "+name,failure);}
            }
        }
        structures.values().forEach(groups->groups.forEach((category,rule)->
                rule.entries().forEach(entry->categories.putIfAbsent(entry.type(),category))));
        if(biomes.isEmpty())throw new IOException("no biome spawn settings");
        return new StockSpawnSettings(biomes,categories,climates,structures,costs,dimensionLights,explicitGenerationProbability,stockBiomeGenerationProbability);
    }
    /** Exact negative source branch: the stock NoiseBasedChunkGenerator
     * uses the top corner biome and the decoration stream. No geometry,
     * constructors or regional mob draw exist before an accepted pack.
     * Unknown/non-default chance and every positive first draw are refused;
     * this is not a substitute for the live positive farm owner. */
    public boolean provesNoInitialFarm(long seed,calcite.world.ChunkPos at,calcite.world.WorldChunk world){
        String biome=((calcite.wire.NbtCodec.StringTag)calcite.world.VanillaWorldRegistries.v26_4_1().biomes()
                .encode(world.biome(0,world.maxYExclusive()-1,0))).value();
        if(!defaultGenerationProbability("minecraft:overworld",biome))return false;
        if(entries(biome,"creature").isEmpty())return true;
        return zeroInitialFarmRoll(seed,at);
    }
    public static boolean zeroInitialFarmRoll(long seed,calcite.world.ChunkPos at){
        var selection=calcite.world.WorldgenRandom.legacy(0);
        selection.setDecorationSeed(seed,at.x()*16,at.z()*16);
        return selection.nextFloat()>=.1f;
    }
    boolean defaultGenerationProbability(String dimensionType,String biome){
        return dimensionLights.containsKey(dimensionType)&&biomes.containsKey(biome)
                &&!explicitGenerationProbability.contains("dimension:"+dimensionType)&&!explicitGenerationProbability.contains(biome);
    }
    /** Native static generation chance, in the pinned full stock owner only.
     * A non-scalar biome or dimension change is not implicitly defaulted. */
    Optional<Float> stockGenerationProbability(String dimensionType,String biome){
        if(!dimensionLights.containsKey(dimensionType)||!biomes.containsKey(biome)||
                explicitGenerationProbability.contains("dimension:"+dimensionType))return Optional.empty();
        return explicitGenerationProbability.contains(biome)?Optional.ofNullable(stockBiomeGenerationProbability.get(biome)):Optional.of(.1f);
    }
    MonsterLight monsterLight(String dimensionType){
        var light=dimensionLights.get(dimensionType);
        if(light==null)throw new IllegalArgumentException("unknown stock dimension type "+dimensionType);
        return light;
    }
    List<Entry> entries(String biome,String category){return biomes.getOrDefault(biome,Map.of()).getOrDefault(category,List.of());}
    Map<String,Map<String,SpawnOverride>> structures(){return structures;}
    SpawnCost cost(String biome,String type){return costs.getOrDefault(biome,Map.of()).get(type);}
    private static double decimal(Object n){if(n instanceof JsonReader.NumberToken t)return Double.parseDouble(t.text());throw new IllegalArgumentException("number");}
    String category(String type){return categories.get(type);}
    boolean hasPrecipitation(String biome){
        var climate=climates.get(biome);
        return climate!=null&&climate.precipitation();
    }
    java.util.Optional<Float> precipitationTemperature(String biome,int x,int y,int z,int seaLevel){
        var climate=climates.get(biome);
        return climate==null?java.util.Optional.empty():java.util.Optional.of(StockClimateNoise.temperatureAt(
                climate.temperature(),climate.frozen(),x,y,z,seaLevel));
    }
    /** Whether precipitation falls as rain at the supplied position. */
    boolean rains(String biome,int x,int y,int z,int seaLevel){
        var climate=climates.get(biome);
        if(climate==null||!climate.precipitation())return false;
        return StockClimateNoise.temperatureAt(climate.temperature(),climate.frozen(),x,y,z,seaLevel)>=.15f;
    }
    private static Entry spawner(String type,Map<?,?> fields)throws IOException{
        int weight=number(fields.get("weight")),min,max;boolean uniform=false;
        var count=fields.get("count");
        if(count instanceof Map<?,?> bounds){
            if("minecraft:uniform".equals(bounds.get("type"))){
                uniform=true;min=number(bounds.get("min_inclusive"));max=number(bounds.get("max_inclusive"));
            }else if("minecraft:constant".equals(bounds.get("type")))min=max=number(bounds.get("value"));
            else throw new IOException("unsupported spawn count provider "+bounds.get("type"));
        }else if(count!=null)min=max=number(count);
        else{
            min=number(fields.get(fields.containsKey("min_count")?"min_count":"minCount"));
            max=number(fields.get(fields.containsKey("max_count")?"max_count":"maxCount"));uniform=min!=max;
        }
        if(weight<=0||min<1||max<min||max>128)throw new IOException("invalid spawn entry");
        return new Entry(type,weight,min,max,uniform);
    }

    private static int number(Object n){if(n instanceof JsonReader.NumberToken t)return Integer.parseInt(t.text());throw new IllegalArgumentException("number");}
}
