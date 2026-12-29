package calcite.pack;

import calcite.wire.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Ordinary selected dimension identity and retained holder integrity. */
public final class RetainedDimensionHoldersTest {
    private static final String GROUP="minecraft:dimension_type";
    private record Input(Map<String,byte[]> files,Map<String,byte[]> entries,List<String> names,List<String> errors,List<String> burn){}
    private static Map<String,Input> fixtures()throws IOException{
        var all=new LinkedHashMap<String,Input>();var hex=HexFormat.of();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(RetainedDimensionHoldersTest.class
                .getResourceAsStream("retained-dimension-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var f=line.split("\t",-1);
                var input=all.computeIfAbsent(f[1],ignored->new Input(new LinkedHashMap<>(),new LinkedHashMap<>(),new ArrayList<>(),new ArrayList<>(),new ArrayList<>()));
                switch(f[0]){
                    case "file" -> input.files.put(f[2],hex.parseHex(f[3]));
                    case "entry" -> input.entries.put(f[2],hex.parseHex(f[3]));
                    case "names" -> input.names.addAll(List.of(f[2].split(",")));
                    case "tag" -> {
                        input.burn.add(f[2]);
                        if(!f[3].equals("-"))input.burn.addAll(List.of(new String(hex.parseHex(f[3]),StandardCharsets.UTF_8).split(",")));
                    }
                    case "result" -> {if(f[2].equals("refused"))input.errors.add(new String(hex.parseHex(f[3]),StandardCharsets.UTF_8));}
                    default -> throw new AssertionError("unexpected native row");
                }
            }
        }
        return all;
    }
    private static void erase(Path p)throws IOException{
        if(Files.exists(p))try(var paths=Files.walk(p)){for(var x:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(x);}
    }
    private static void install(Path pack,Input input)throws IOException{
        erase(pack);
        for(var f:input.files.entrySet()){
            Path p=pack.resolve(f.getKey());Files.createDirectories(p.getParent());Files.write(p,f.getValue());
        }
    }
    private static byte[] packet(PinnedVanillaRegistrySnapshot r,boolean full)throws IOException{
        return StockBiomePacketWitness.packet(r,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(GROUP));
    }
    private static void refusal(SavedWorldStart saved,PinnedVanillaRegistrySnapshot r,String reason)throws IOException{
        for(int attempt=0;attempt<2;attempt++)try{
            saved.registry(r);throw new AssertionError("retained invalid dimension admitted");
        }catch(IOException refused){check(refused.getMessage().contains(reason),refused.toString());}
    }
    private static int compare(PinnedVanillaRegistrySnapshot bound,PinnedVanillaRegistrySnapshot stock,Input input)throws IOException{
        check(input.names.equals(bound.entryNamesById(GROUP)),"final native dimension IDs differ");
        var actualBurn=new ArrayList<String>();
        var burn=ConfigurationPackets.readTags(bound.tagPacket()).stream().filter(g->g.registry().equals("minecraft:block"))
                .flatMap(g->g.tags().stream()).filter(t->t.name().equals("minecraft:infiniburn_end")).findFirst();
        actualBurn.add(burn.isPresent()?"present":"absent");
        if(burn.isPresent())for(int n:burn.orElseThrow().ids())actualBurn.add(calcite.world.VanillaWorldRegistries.v26_4_1().blockName(n));
        check(input.burn.equals(actualBurn),"effective native infiniburn tag differs");
        int bytes=0;
        for(boolean full:List.of(false,true)){
            var rows=ConfigurationPackets.readRegistry(packet(bound,full)).entries();
            var original=ConfigurationPackets.readRegistry(packet(stock,full)).entries();
            check(rows.size()==original.size(),"dimension ordinal cardinality changed");
            for(int i=0;i<rows.size();i++){
                var got=rows.get(i);var old=original.get(i);var nativeValue=input.entries.get(got.id());
                if(nativeValue!=null){
                    byte[] nbt=NbtCodec.writeNetwork(got.data());check(Arrays.equals(nativeValue,nbt),"authored native dimension bytes differ: "+got.id());
                    bytes+=nbt.length;
                }else check(got.equals(old),"unrelated stock dimension body changed: "+got.id());
            }
        }
        return bytes;
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(cfg);var stock=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var cases=fixtures();var temp=Files.createTempDirectory("retained-dimension-holders");var world=temp.resolve("world");
        int passed=0,refused=0,bytes=0;
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var pack=world.resolve("datapacks/fixture");var settings=world.resolve("data/minecraft/world_gen_settings.dat");
            byte[] originalSettings=Files.readAllBytes(settings);
            for(var row:cases.entrySet()){
                var name=row.getKey();var input=row.getValue();install(pack,input);
                if(name.equals("remove_caves")){
                    check(!input.names.contains("minecraft:overworld_caves")&&input.names.size()==3,"native did not actually remove caves ID");
                    try(var saved=SavedWorldStart.open(world)){
                        refusal(saved,stock,"filtered synchronized registry entry is unsupported: minecraft:dimension_type / minecraft:overworld_caves");
                    }refused++;
                }else if(!input.errors.isEmpty()){
                    String reason="Missing tag: 'minecraft:infiniburn_end' in 'minecraft:block'";
                    check(input.errors.getFirst().contains(reason),"unexpected native dimension refusal");
                    try(var saved=SavedWorldStart.open(world)){refusal(saved,stock,reason);}
                    refused++;
                }else{
                    byte[] firstFull=null,firstCompact=null,firstTags=null;
                    for(int cold=0;cold<2;cold++)try(var saved=SavedWorldStart.open(world)){
                        var bound=saved.registry(stock);bytes+=compare(bound,stock,input);
                        if(cold==0){firstFull=packet(bound,true);firstCompact=packet(bound,false);firstTags=bound.tagPacket();}
                        else check(Arrays.equals(firstFull,packet(bound,true))&&Arrays.equals(firstCompact,packet(bound,false))
                                &&Arrays.equals(firstTags,bound.tagPacket()),"cold packet drift "+name);
                    }passed++;
                }
                for(var f:input.files.entrySet())check(Arrays.equals(f.getValue(),Files.readAllBytes(pack.resolve(f.getKey()))),
                        "selected pack changed: "+name);
                install(pack,cases.get("stock"));
                try(var saved=SavedWorldStart.open(world)){
                    var repaired=saved.registry(stock);check(Arrays.equals(packet(stock,true),packet(repaired,true))
                            &&Arrays.equals(packet(stock,false),packet(repaired,false))&&Arrays.equals(stock.tagPacket(),repaired.tagPacket()),
                            "cold repair changed stock view "+name);
                }
            }
            // A prospective inherited table with no current pack changes
            // cannot bypass the retained-holder freeze.
            install(pack,cases.get("filter_burn"));
            var detached=ServerDataPacks.open(world,Optional.empty(),1);
            var inherited=stock.withDataPackTags(detached);
            check(ConfigurationPackets.readTags(inherited.tagPacket()).stream().filter(g->g.registry().equals("minecraft:block"))
                    .flatMap(g->g.tags().stream()).noneMatch(t->t.name().equals("minecraft:infiniburn_end")),
                    "fixture didn't remove inherited tag");
            erase(pack);
            try(var saved=SavedWorldStart.open(world)){
                refusal(saved,inherited,"Missing tag: 'minecraft:infiniburn_end' in 'minecraft:block'");
                saved.registry(stock);
            }
            check(Arrays.equals(originalSettings,Files.readAllBytes(settings)),"worldgen settings changed");
        }finally{erase(temp);}
        check(passed==5&&refused==3,"eight native selections");
        System.out.printf("dimension freeze: %d native positives twice cold, %d authored native NBT bytes, %d scope/holder refusals, eight exact cold repairs, inherited no-pack bypass refused%n",
                passed,bytes,refused);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
