package calcite.pack;

import calcite.wire.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Run native winning-file fixtures through cold ordinary world admission. */
public final class FrozenTimelineMarkersTest {
    private record Case(Map<String,byte[]> files,Map<String,byte[]> entries,String error) {}
    private record Packets(byte[] full,byte[] compact,byte[] tags) {
        void same(Packets other,String why){
            check(Arrays.equals(full,other.full)&&Arrays.equals(compact,other.compact)&&Arrays.equals(tags,other.tags),why);
        }
    }
    private static Map<String,Case> cases()throws IOException {
        var hex=HexFormat.of();var files=new LinkedHashMap<String,Map<String,byte[]>>();
        var entries=new LinkedHashMap<String,Map<String,byte[]>>();var cases=new LinkedHashMap<String,Case>();
        try(var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(FrozenTimelineMarkersTest.class
                .getResourceAsStream("timeline-marker-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=input.readLine())!=null;){
                var f=line.split("\t",-1);
                switch(f[0]){
                    case "file" -> files.computeIfAbsent(f[1],k->new LinkedHashMap<>()).put(f[2],hex.parseHex(f[3]));
                    case "entry" -> entries.computeIfAbsent(f[1],k->new LinkedHashMap<>()).put(f[2],hex.parseHex(f[3]));
                    case "result" -> cases.put(f[1],new Case(files.get(f[1]),entries.getOrDefault(f[1],Map.of()),
                            f[2].equals("ok")?null:new String(hex.parseHex(f[3]),StandardCharsets.UTF_8)));
                    default -> throw new AssertionError("unexpected fixture row");
                }
            }
        }
        return cases;
    }
    private static void erase(Path root)throws IOException{
        if(Files.exists(root))try(var paths=Files.walk(root)){
            for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }
    }
    private static void install(Path packs,Case input)throws IOException{
        erase(packs.resolve("lower"));erase(packs.resolve("upper"));
        for(var e:input.files.entrySet()){
            var path=packs.resolve(e.getKey());Files.createDirectories(path.getParent());Files.write(path,e.getValue());
        }
    }
    private static void unchanged(Path packs,Case input)throws IOException{
        for(var e:input.files.entrySet())check(Arrays.equals(e.getValue(),Files.readAllBytes(packs.resolve(e.getKey()))),
                "mutated selected input "+e.getKey());
    }
    private static Packets open(Path world,PinnedVanillaRegistrySnapshot base,Case input)throws Exception{
        try(var save=SavedWorldStart.open(world)){
            var bound=save.registry(base);
            var index=PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf("minecraft:timeline");
            var full=StockBiomePacketWitness.packet(bound,true,index);
            var compact=StockBiomePacketWitness.packet(bound,false,index);
            for(var packet:List.of(full,compact)){
                var entries=ConfigurationPackets.readRegistry(packet).entries();
                var authored=new LinkedHashSet<String>();
                for(var entry:entries)if(!entry.id().startsWith("minecraft:")){
                    authored.add(entry.id());var expected=input.entries.get(entry.id());
                    check(expected!=null&&Arrays.equals(expected,NbtCodec.writeNetwork(entry.data())),
                            "native timeline NBT mismatch for "+entry.id());
                }
                check(input.entries.keySet().equals(authored),"custom names differ from native");
            }
            return new Packets(full,compact,bound.tagPacket());
        }
    }
    public static void main(String[] args)throws Exception {
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var base=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var cases=cases();var good=cases.get("distinct_clock");var temp=Files.createTempDirectory("frozen-timeline-markers");
        int valid=0,invalid=0,bytes=0;
        try{
            var world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            var packs=world.resolve("datapacks");var settings=world.resolve("data/minecraft/world_gen_settings.dat");
            var before=Files.readAllBytes(settings);
            // A nonpristine incoming registry can already contain the collision even when
            // this world's selected pack set contributes no timeline JSON.
            var same=(NbtCodec.CompoundTag)NbtCodec.readNetwork(good.entries.get("fixture:visual_a"));
            var inherited=base.withSortedRegistryEntries(Map.of("minecraft:timeline",
                    Map.of("fixture:visual_a",same,"fixture:visual_b",same)));
            try(var save=SavedWorldStart.open(world)){
                try{save.registry(inherited);throw new AssertionError("inherited invalid timeline table admitted");}
                catch(IOException refused){check(cases.get("replacement_conflict").error.equals(refused.getMessage()),
                        "inherited timeline error: "+refused.getMessage());}
                save.registry(base); // A refused prospective snapshot does not poison the verified base.
            }
            install(packs,good);var known=open(world,base,good);
            for(var e:cases.entrySet()){
                var name=e.getKey();var input=e.getValue();install(packs,input);
                if(input.error==null){
                    open(world,base,input).same(open(world,base,input),"cold packets "+name);
                    bytes+=4*input.entries.values().stream().mapToInt(a->a.length).sum();valid++;
                }else{
                    try(var save=SavedWorldStart.open(world)){
                        for(int attempt=0;attempt<2;attempt++){
                            try{save.registry(base);throw new AssertionError("native-refused registry admitted: "+name);}
                            catch(IOException actual){
                                check(input.error.equals(actual.getMessage()),"wrong native diagnostic "+name+": "+actual.getMessage());
                            }
                        }
                    }
                    unchanged(packs,input);install(packs,good);known.same(open(world,base,good),"repair "+name);
                    invalid++;
                    continue;
                }
                unchanged(packs,input);
            }
            check(Arrays.equals(before,Files.readAllBytes(settings)),"changed worldgen settings");
        }finally{erase(temp);}
        check(valid==4&&invalid==6,"missing native cases");
        System.out.printf("timeline freeze: %d native successes twice cold, %d native bytes full/compact, %d exact native errors on bind and retry, %d exact cold repairs%n",
                valid,bytes,invalid,invalid);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
