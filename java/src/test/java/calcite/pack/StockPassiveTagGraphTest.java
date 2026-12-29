package calcite.pack;

import calcite.wire.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Selected tag dependencies must be rebuilt from declarations, including stock parents. */
public final class StockPassiveTagGraphTest {
    private static final List<String> GROUPS=List.of("minecraft:instrument","minecraft:timeline");
    private record Inputs(Map<String,byte[]> files,Map<String,Map<String,List<String>>> tags,List<String> errors){}
    private static Map<String,Inputs> cases()throws IOException{
        var byCase=new LinkedHashMap<String,Inputs>();var hex=HexFormat.of();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockPassiveTagGraphTest.class
                .getResourceAsStream("passive-tag-native.tsv")),StandardCharsets.UTF_8))){
            for(String row;(row=reader.readLine())!=null;){
                var f=row.split("\t",-1);
                var in=byCase.computeIfAbsent(f[1],ignored->new Inputs(new LinkedHashMap<>(),new LinkedHashMap<>(),new ArrayList<>()));
                switch(f[0]){
                    case "file" -> in.files.put(f[2],hex.parseHex(f[3]));
                    case "tag" -> {
                        String text=f[4].equals("-")?"":new String(hex.parseHex(f[4]),StandardCharsets.UTF_8);
                        in.tags.computeIfAbsent(f[2],g->new LinkedHashMap<>()).put(f[3],text.isEmpty()?List.of():List.of(text.split(",")));
                    }
                    case "result" -> {
                        if(f[2].equals("refused"))in.errors.add(new String(hex.parseHex(f[3]),StandardCharsets.UTF_8));
                        else check(f[2].equals("ok"),"unexpected native status "+f[1]);
                    }
                    default -> throw new AssertionError("unexpected source fixture row "+f[0]);
                }
            }
        }
        return byCase;
    }
    private static void erase(Path path)throws IOException{
        if(Files.exists(path))try(var paths=Files.walk(path)){
            for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }
    }
    private static void install(Path packs,Inputs in)throws IOException{
        erase(packs.resolve("lower"));erase(packs.resolve("upper"));
        for(var row:in.files.entrySet()){
            Path p=packs.resolve(row.getKey());Files.createDirectories(p.getParent());Files.write(p,row.getValue());
        }
    }
    private static int compare(PinnedVanillaRegistrySnapshot registry,PinnedVanillaRegistrySnapshot stock,Inputs input,String name)throws IOException{
        int matched=0;
        for(String group:GROUPS){
            var expected=input.tags.get(group);
            check(expected.equals(registry.namedTags(group)),name+" "+group+" expected "+expected+" got "+registry.namedTags(group));
            check(stock.entryNamesById(group).equals(registry.entryNamesById(group)),name+" registry IDs changed");
            int slot=PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(group);
            for(boolean full:List.of(false,true))
                check(Arrays.equals(StockBiomePacketWitness.packet(stock,full,slot),StockBiomePacketWitness.packet(registry,full,slot)),
                    name+" changed registry entries");
            matched+=expected.size();
        }
        return matched;
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(cfg);var stock=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var cases=cases();var temp=Files.createTempDirectory("stock-passive-tag-graph");var world=temp.resolve("world");
        int matched=0,accepted=0,refused=0;
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var packs=world.resolve("datapacks");var settings=world.resolve("data/minecraft/world_gen_settings.dat");
            byte[] before=Files.readAllBytes(settings);
            install(packs,cases.get("stock"));
            byte[] stockWire;try(var saved=SavedWorldStart.open(world)){stockWire=saved.registry(stock).tagPacket();}
            for(var row:cases.entrySet()){
                var name=row.getKey();var input=row.getValue();install(packs,input);
                if(input.errors.isEmpty()){
                    byte[] first=null;
                    for(int cold=0;cold<2;cold++)try(var saved=SavedWorldStart.open(world)){
                        var bound=saved.registry(stock);matched+=compare(bound,stock,input,name);
                        if(cold==0)first=bound.tagPacket();
                        else check(Arrays.equals(first,bound.tagPacket()),name+" different cold wire tags");
                    }
                    accepted++;
                }else{
                    try(var saved=SavedWorldStart.open(world)){
                        for(int attempt=0;attempt<2;attempt++){
                            try{saved.registry(stock);throw new AssertionError("native refused tag graph admitted "+name);}
                            catch(IOException e){
                                check(e.getMessage().lines().allMatch(input.errors.getFirst()::contains),
                                        "wrong retained holder error "+name+": "+e.getMessage());
                            }
                        }
                    }
                    refused++;
                }
                for(var f:input.files.entrySet())check(Arrays.equals(f.getValue(),Files.readAllBytes(packs.resolve(f.getKey()))),
                        name+" selected files changed");
                if(!input.errors.isEmpty()){
                    install(packs,cases.get("stock"));
                    try(var saved=SavedWorldStart.open(world)){check(Arrays.equals(stockWire,saved.registry(stock).tagPacket()),name+" cold repair changed stock tags");}
                }
            }
            check(Arrays.equals(before,Files.readAllBytes(settings)),"worldgen settings changed");
            // The retained dependency graph must follow the derived snapshot, not
            // magically restore stock declarations on later bound layers.
            install(packs,cases.get("instrument_layers"));PinnedVanillaRegistrySnapshot intermediate;
            try(var saved=SavedWorldStart.open(world)){intermediate=saved.registry(stock);}
            install(packs,cases.get("instrument_replace"));
            try(var saved=SavedWorldStart.open(world)){
                var derived=saved.registry(intermediate);
                check(derived.namedTags(GROUPS.getFirst()).get("minecraft:goat_horns")
                        .equals(List.of("minecraft:feel_goat_horn","minecraft:yearn_goat_horn")),
                        "derived snapshot lost previous source dependency");
            }
        }finally{erase(temp);}
        check(cases.size()==11&&accepted==9&&refused==2,"eleven native selections");
        System.out.printf("stock passive tag graph: %d owned local selections twice cold, %d native tag rows with exact members/order, %d matching holder refusals and cold repairs, unchanged entry IDs/full/compact NBT%n",
                accepted,matched,refused);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
