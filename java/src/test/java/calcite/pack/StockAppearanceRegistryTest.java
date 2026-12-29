package calcite.pack;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Full native variant codec and physical stock texture-only registry replacements. */
public final class StockAppearanceRegistryTest {
    private record Row(String group,String id,byte[] json,byte[] nbt){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void same(Row row,byte[] actual)throws Exception{
        if(!Arrays.equals(row.nbt(),actual))throw new AssertionError(row.group()+"/"+row.id()+" differs at "+Arrays.mismatch(row.nbt(),actual)
                +"; expected "+NbtCodec.readNetwork(row.nbt())+"; actual "+NbtCodec.readNetwork(actual));
    }
    private static String string(byte[] bytes){return new String(bytes,StandardCharsets.UTF_8);}
    private static byte[] utf8(String text){return text.getBytes(StandardCharsets.UTF_8);}
    private static final String META="{\"pack\":{\"description\":\"stock appearances\",\"min_format\":129,\"max_format\":129}}";
    private static void reject(Path world,PinnedVanillaRegistrySnapshot base,String reason)throws Exception{
        try(var owner=SavedWorldStart.open(world)){
            try{owner.registry(base);throw new AssertionError("out-of-scope appearance admitted: "+reason);}
            catch(IOException refused){check(refused.getMessage().contains(reason),refused.toString());}
        }
    }
    private static Path put(Path root,String path,byte[] data)throws IOException{
        Path file=root.resolve(path);Files.createDirectories(file.getParent());Files.write(file,data);return file;
    }
    private static ConfigurationPackets.RegistryData registry(PinnedVanillaRegistrySnapshot snapshot,String group,boolean full)throws Exception{
        return ConfigurationPackets.readRegistry(StockBiomePacketWitness.packet(snapshot,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf("minecraft:"+group)));
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var base=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var oracle=new RegistrySnapshotOracle(base);
        var rows=new ArrayList<Row>();var hex=HexFormat.of();
        try(var in=StockAppearanceRegistryTest.class.getResourceAsStream("/calcite/pack/stock-appearance-native.tsv")){
            if(in==null)throw new AssertionError("native stock appearance vectors missing");
            var reader=new java.io.BufferedReader(new java.io.InputStreamReader(in,StandardCharsets.UTF_8));
            for(String line;(line=reader.readLine())!=null;){var f=line.split("\\t");rows.add(new Row(f[0],f[1],hex.parseHex(f[2]),hex.parseHex(f[3])));}
        }
        check(rows.size()==23,"all 23 stock variants");long bytes=0;var groups=new TreeSet<String>();
        for(Row row:rows){
            groups.add(row.group());var refs=new ArrayList<SavedDimensions.Reference>();
            var decoded=OrdinaryRegistryCodec.read(row.group(),row.json(),oracle,new SavedDimensions.Bindings(id->false,Set.of(),refs));
            check(decoded.error()==null,"native stock row refused");same(row,decoded.packet());bytes+=row.nbt().length;
            check(!((CompoundTag)NbtCodec.readNetwork(decoded.packet())).children().containsKey("spawn_conditions"),"selector leaked to network");
        }
        check(groups.size()==6,"six native variant families");
        var temp=Files.createTempDirectory("stock-appearance-owner");var world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var pack=Files.createDirectories(world.resolve("datapacks/appearance"));var data=Files.createDirectories(pack.resolve("data/minecraft"));
            Files.writeString(pack.resolve("pack.mcmeta"),META);
            for(Row row:rows)put(data,row.group()+"/"+row.id().substring(10)+".json",row.json());
            var settings=world.resolve("data/minecraft/world_gen_settings.dat");byte[] priorSettings=Files.readAllBytes(settings);
            var cold=new HashMap<String,byte[]>();long compared=0;
            for(int turn=0;turn<2;turn++)try(var save=SavedWorldStart.open(world)){
                var owner=save.registry(base);
                for(String group:groups){
                    String registry="minecraft:"+group;
                    check(owner.entryNamesById(registry).equals(base.entryNamesById(registry)),"stock ordinals remapped: "+registry);
                    for(boolean full:List.of(false,true)){
                        var packet=registry(owner,group,full);
                        for(Row row:rows)if(row.group().equals(group)){
                            var value=packet.entries().stream().filter(e->e.id().equals(row.id())).findFirst().orElseThrow();
                            same(row,NbtCodec.writeNetwork(value.data()));compared+=row.nbt().length;
                        }
                        byte[] raw=StockBiomePacketWitness.packet(owner,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(registry));
                        String k=group+full;if(turn==0)cold.put(k,raw);else check(Arrays.equals(cold.get(k),raw),"cold registry changed "+k);
                    }
                }
            }
            for(Row row:rows)check(Arrays.equals(row.json(),Files.readAllBytes(data.resolve(row.group()+"/"+row.id().substring(10)+".json"))),"source appearance modified");
            check(Arrays.equals(priorSettings,Files.readAllBytes(settings)),"world generator settings changed");
            var nonpristine=base.withRegistryEntries(Map.of("minecraft:world_clock",Map.of("minecraft:overworld",new CompoundTag(Map.of()))));
            reject(world,nonpristine,"stock appearance requires the pristine verified registry");
            Row wolf=rows.stream().filter(r->r.group().equals("wolf_variant")&&r.id().equals("minecraft:ashen")).findFirst().orElseThrow();
            Row cow=rows.stream().filter(r->r.group().equals("cow_variant")&&r.id().equals("minecraft:cold")).findFirst().orElseThrow();
            Path foreign=put(pack,"data/fixture/wolf_variant/new.json",wolf.json());
            reject(world,base,"new appearance registry ID is unsupported");check(Arrays.equals(wolf.json(),Files.readAllBytes(foreign)),"foreign input changed");Files.delete(foreign);
            Path p=data.resolve("wolf_variant/ashen.json");
            byte[] changed=utf8(string(wolf.json()).replace("minecraft:snowy_taiga","minecraft:forest"));
            check(!Arrays.equals(changed,wolf.json()),"selector test wasn't changed");Files.write(p,changed);
            reject(world,base,"stock appearance selector/model refused");check(Arrays.equals(changed,Files.readAllBytes(p)),"selector repaired without authority");Files.write(p,wolf.json());
            p=data.resolve("cow_variant/cold.json");changed=utf8(string(cow.json()).replace("\"model\":\"cold\"","\"model\":\"normal\""));
            check(!Arrays.equals(changed,cow.json()),"model test wasn't changed");Files.write(p,changed);
            reject(world,base,"stock appearance selector/model refused");Files.write(p,cow.json());
            p=data.resolve("wolf_variant/ashen.json");changed=utf8(string(wolf.json()).replace("\"priority\":1","\"priority\":2"));
            check(!Arrays.equals(changed,wolf.json()),"priority test wasn't changed");Files.write(p,changed);
            reject(world,base,"stock appearance selector/model refused");Files.write(p,wolf.json());
            Path tag=put(pack,"data/minecraft/tags/worldgen/biome/spawns_cold_variant_farm_animals.json",utf8("{\"values\":[\"minecraft:desert\"]}"));
            reject(world,base,"custom biome data/tag changes");Files.delete(tag);
            Path biome=put(pack,"data/minecraft/worldgen/biome/plains.json",utf8("{\"has_precipitation\":true,\"temperature\":0.2,\"downfall\":0.2,\"effects\":{\"water_color\":0},\"carvers\":[],\"features\":[]}"));
            reject(world,base,"custom biome data/tag changes");Files.delete(biome);
            Files.writeString(pack.resolve("pack.mcmeta"),META.substring(0,META.length()-1)+",\"filter\":{\"block\":[{\"namespace\":\"minecraft\",\"path\":\"tags/worldgen/biome/spawns_cold_variant_farm_animals.json\"}]}}");
            reject(world,base,"filtered stock biome tag");Files.writeString(pack.resolve("pack.mcmeta"),META);
            System.out.println("native stock appearance: 23 rows in 6 families, "+bytes+" exact bytes; full/compact "+compared+" exact cold bytes, 23 fixed ordinals, 8 physical refusal controls");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
