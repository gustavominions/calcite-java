package calcite.pack;

import calcite.wire.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native freeze evidence over actual local cold ordinary-world registries. */
public final class FrozenRegistryHoldersTest {
    private record Input(Map<String,byte[]> files,String status,byte[] data,List<String> members) {}
    private static final String DIM="minecraft:dimension_type",TIMELINE="minecraft:timeline";
    private static final HexFormat HEX=HexFormat.of();
    private static final String ID="fixture:preview";
    private static byte[] dimension(PinnedVanillaRegistrySnapshot registry,boolean full)throws IOException {
        return StockBiomePacketWitness.packet(registry,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(DIM));
    }
    private static byte[] actual(PinnedVanillaRegistrySnapshot registry, boolean full)throws IOException{
        var entry=ConfigurationPackets.readRegistry(dimension(registry,full)).entries().stream()
                .filter(e->e.id().equals(ID)).findFirst().orElseThrow();
        return NbtCodec.writeNetwork(entry.data());
    }
    public static void main(String[] args)throws Exception {
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var base=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var fixtures=new LinkedHashMap<String,Map<String,byte[]>>();var inputs=new LinkedHashMap<String,Input>();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(FrozenRegistryHoldersTest.class
                .getResourceAsStream("frozen-registry-holders-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("file"))fixtures.computeIfAbsent(f[1],ignored->new LinkedHashMap<>()).put(f[2],HEX.parseHex(f[3]));
                else if(f[0].equals("result")){
                    inputs.put(f[1],new Input(Map.copyOf(fixtures.get(f[1])),f[2],HEX.parseHex(f[3]),
                            f[4].isEmpty()||f[4].equals("-")?List.of():List.of(f[4].split(","))));
                }else throw new AssertionError("unknown native fixture row");
            }
        }
        check(inputs.size()==11,"eleven native cases");
        var temp=Files.createTempDirectory("frozen-registry-holders");
        var world=temp.resolve("world");
        int nativeBytes=0,valid=0,invalid=0,repaired=0;
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            Path settings=world.resolve("data/minecraft/world_gen_settings.dat");
            byte[] originalSettings=Files.readAllBytes(settings);
            var pack=world.resolve("datapacks/preview");
            var firstInput=inputs.get("valid");
            install(pack,firstInput.files());
            var one=ServerDataPacks.open(world,Optional.empty(),1);
            var two=ServerDataPacks.open(world,Optional.empty(),1);
            try{ServerRegistryEntries.bind(two,base,ServerDimensionTypes.load(one));
                throw new AssertionError("foreign captured dimension definitions accepted");}
            catch(IOException expected){
                check(expected.getMessage().contains("not owned by the selected pack snapshot"),"wrong owner mismatch refusal");
            }
            List<String> realms=null;
            byte[] goodFull=null,goodCompact=null,goodTags=null;
            for(var entry:inputs.entrySet()){
                var name=entry.getKey();var input=entry.getValue();install(pack,input.files());
                if(input.status().equals("ok")){
                    byte[] firstFull=null,firstCompact=null,firstTags=null;
                    for(int cold=0;cold<2;cold++)try(var save=SavedWorldStart.open(world)){
                        var bound=save.registry(base);
                        if(realms==null)realms=save.realms().stream().map(Object::toString).toList();
                        else check(realms.equals(save.realms().stream().map(Object::toString).toList()),"realm roster "+name);
                        var members=bound.namedTags(TIMELINE).get("fixture:active");
                        check(members!=null&&members.equals(input.members()),"final built tag "+name+": "+members);
                        for(boolean full:List.of(true,false)){
                            byte[] got=actual(bound,full);
                            check(Arrays.equals(input.data(),got),"native dimension bytes "+name+" at "+Arrays.mismatch(input.data(),got));
                            nativeBytes+=got.length;
                        }
                        byte[] full=dimension(bound,true),compact=dimension(bound,false),tags=bound.tagPacket();
                        if(cold==0){firstFull=full;firstCompact=compact;firstTags=tags;}
                        else check(Arrays.equals(firstFull,full)&&Arrays.equals(firstCompact,compact)&&Arrays.equals(firstTags,tags),
                                "registry packets changed after cold reopen "+name);
                        if(name.equals("valid")){goodFull=full;goodCompact=compact;goodTags=tags;}
                    }
                    valid++;
                }else{
                    String reason=new String(input.data(),StandardCharsets.UTF_8);
                    try(var save=SavedWorldStart.open(world)){
                        try{save.registry(base);throw new AssertionError("native-refused registry admitted: "+name);}
                        catch(IOException failure){
                            String message=failure.getMessage();
                            if(!message.contains(reason))throw new AssertionError(name+" expected native reason "+reason+"; got "+message,failure);
                        }
                        // No partial registry/tag packet is available, including on retry.
                        try{save.registry(base);throw new AssertionError("refused registry re-published: "+name);}
                        catch(IOException expected){}
                    }
                    invalid++;
                    sameFiles(pack,input.files());
                    install(pack,firstInput.files());
                    try(var save=SavedWorldStart.open(world)){
                        var bound=save.registry(base);
                        check(Arrays.equals(goodFull,dimension(bound,true))&&Arrays.equals(goodCompact,dimension(bound,false))
                                &&Arrays.equals(goodTags,bound.tagPacket()),"repair changed known-good registry "+name);
                    }
                    repaired++;
                    continue;
                }
                sameFiles(pack,input.files());
            }
            check(Arrays.equals(originalSettings,Files.readAllBytes(settings)),"registry validation changed world-generator settings");
        }finally{erase(temp);}
        check(valid==3&&invalid==8&&repaired==8,"case inventory");
        System.out.println("native final holder freeze: "+valid+" successful cases x2 cold, "+nativeBytes+" native NBT bytes, "+invalid+
                " exact native refusal reasons, "+repaired+" repaired cold snapshots with identical full/compact/tag bytes");
    }
    private static void install(Path pack,Map<String,byte[]> files)throws IOException{
        erase(pack);
        for(var file:files.entrySet()){
            var path=pack.resolve(file.getKey());
            Files.createDirectories(path.getParent());Files.write(path,file.getValue());
        }
    }
    private static void sameFiles(Path pack,Map<String,byte[]> files)throws IOException{
        for(var row:files.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(pack.resolve(row.getKey()))),
                "selected data file changed "+row.getKey());
    }
    private static void erase(Path root)throws IOException{
        if(!Files.exists(root))return;
        try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
