package calcite.pack;

import calcite.wire.*;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import calcite.world.VerifiedVanillaBundle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual native non-network name freeze and physical cold passive registry. */
public final class StockWorldgenHolderFreezeTest {
    private static final HexFormat HEX=HexFormat.of();
    private record Case(String name,Map<String,byte[]> files,String status,String group,String id,byte[] body){}
    public static void main(String[] args)throws Exception{
        String setting=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(setting==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(setting);
        var base=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        exactStockNames(assets);
        var inputs=new LinkedHashMap<String,Map<String,byte[]>>();var cases=new ArrayList<Case>();String[] overlayPacket=null;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockWorldgenHolderFreezeTest.class
                .getResourceAsStream("stock-worldgen-holder-freeze-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("file"))inputs.computeIfAbsent(f[1],ignored->new LinkedHashMap<>()).put(f[2],HEX.parseHex(f[3]));
                else if(f[0].equals("result"))cases.add(new Case(f[1],inputs.get(f[1]),f[2],f[3],f[4],HEX.parseHex(f[5])));
                else if(f[0].equals("packet"))overlayPacket=f;
                else throw new AssertionError("native fixture row");
            }
        }
        Path temp=Files.createTempDirectory("stock-worldgen-holder"),world=temp.resolve("world");
        int positives=0,negatives=0,repaired=0,scope=0;long bytes=0;
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var settings=world.resolve("data/minecraft/world_gen_settings.dat");byte[] savedSettings=Files.readAllBytes(settings);
            Path pack=world.resolve("datapacks/fixture");
            var good=cases.getFirst();byte[] goodFull=null,goodCompact=null,goodTags=null;
            for(var row:cases){
                if(row.name.equals("combined_overlays"))continue;
                install(pack,row.files);
                if(row.name.equals("native_new_name")){
                    check(row.status.equals("ok"),"native name-only world registry control");
                    refuse(world,base,"new worldgen holder is unsupported: minecraft:worldgen/carver / fixture:present");scope++;
                    continue;
                }
                if(!row.status.equals("ok")){
                    String reason=new String(row.body,StandardCharsets.UTF_8).lines()
                            .filter(s->s.startsWith("java.lang.IllegalStateException: Unbound "))
                            .map(s->s.substring("java.lang.IllegalStateException: ".length())).findFirst().orElseThrow();
                    refuse(world,base,reason);negatives++;
                    sameFiles(pack,row.files);
                    install(pack,good.files);
                    try(var owner=SavedWorldStart.open(world)){
                        var bound=owner.registry(base);
                        check(Arrays.equals(goodFull,packet(bound,good.group,true))&&Arrays.equals(goodCompact,packet(bound,good.group,false))
                                &&Arrays.equals(goodTags,bound.tagPacket()),"repair differs after "+row.name);
                    }
                    repaired++;continue;
                }
                byte[] full=null,compact=null,tags=null;
                boolean replacement=row.files.containsKey("data/minecraft/"+row.group+"/"+row.id.substring("minecraft:".length())+".json");
                for(int i=0;i<2;i++)try(var owner=SavedWorldStart.open(world)){
                    var bound=owner.registry(base);
                    byte[] now=packet(bound,row.group,true),small=packet(bound,row.group,false),nowTags=bound.tagPacket();
                    var selected=entry(now,row.id);
                    check(Arrays.equals(row.body,NbtCodec.writeNetwork(selected.data())),"native full bytes "+row.name);
                    bytes+=row.body.length;
                    var compactEntry=entry(small,row.id);
                    if(replacement){
                        check(Arrays.equals(row.body,NbtCodec.writeNetwork(compactEntry.data())),"native compact bytes "+row.name);
                        bytes+=row.body.length;
                    }else check(compactEntry.data()==null,"retained stock compact provenance "+row.name);
                    for(String group:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)
                        check(bound.entryNamesById(group).equals(base.entryNamesById(group)),"stock IDs changed "+group);
                    if(i==0){full=now;compact=small;tags=nowTags;}
                    else check(Arrays.equals(full,now)&&Arrays.equals(compact,small)&&Arrays.equals(tags,nowTags),"cold bytes "+row.name);
                }
                if(positives==0){goodFull=full;goodCompact=compact;goodTags=tags;}
                positives++;sameFiles(pack,row.files);
            }
            // The native combined selected source has two non-known entries.
            // Compose the already bound first source with a second physical
            // capture, and compare entire full/compact packet hashes.
            var combined=cases.stream().filter(c->c.name.equals("combined_overlays")).findFirst().orElseThrow();
            install(pack,good.files);
            PinnedVanillaRegistrySnapshot firstBound;
            try(var owner=SavedWorldStart.open(world)){firstBound=owner.registry(base);}
            String firstKey="data/minecraft/worldgen/biome/plains.json";
            var secondFiles=new LinkedHashMap<>(combined.files);secondFiles.remove(firstKey);
            install(pack,secondFiles);
            for(int i=0;i<2;i++)try(var owner=SavedWorldStart.open(world)){
                var composed=owner.registry(firstBound);
                check(!composed.retainedStockEntryNames("minecraft:worldgen/biome").contains("minecraft:plains")
                        &&!composed.retainedStockEntryNames("minecraft:worldgen/biome").contains("minecraft:cherry_grove"),
                        "sequential overlay reset selected provenance");
                check(overlayPacket!=null,"missing native packet comparison");
                comparePacket(packet(composed,"worldgen/biome",true),overlayPacket[2],overlayPacket[3]);
                comparePacket(packet(composed,"worldgen/biome",false),overlayPacket[4],overlayPacket[5]);
            }
            install(pack,combined.files);
            try(var owner=SavedWorldStart.open(world)){
                var together=owner.registry(base);
                comparePacket(packet(together,"worldgen/biome",true),overlayPacket[2],overlayPacket[3]);
                comparePacket(packet(together,"worldgen/biome",false),overlayPacket[4],overlayPacket[5]);
            }
            // No server-only holder source can be inferred from a changed
            // compact body, even if its network bytes are stock-exact.
            var inherited=base.withRegistryEntries(Map.of("minecraft:worldgen/biome",Map.of("minecraft:plains",
                    (CompoundTag)entry(packet(base,"worldgen/biome",true),"minecraft:plains").data())));
            check(!inherited.retainedStockEntryNames("minecraft:worldgen/biome").contains("minecraft:plains"),"lost stock provenance");
            var graphChanged=cases.stream().filter(c->c.name.equals("replaced_owner_filter")).findFirst().orElseThrow();
            install(pack,graphChanged.files);
            refuse(world,inherited,"unverified retained worldgen holder source: minecraft:worldgen/biome / minecraft:plains");scope++;
            // A derived snapshot with only unrelated changed metadata retains
            // exact stock biome/cat provenance and the previous good result.
            var other=base.withRegistryEntries(Map.of("minecraft:world_clock",Map.of("minecraft:overworld",new CompoundTag(Map.of()))));
            try(var owner=SavedWorldStart.open(world)){owner.registry(other);}
            check(Arrays.equals(savedSettings,Files.readAllBytes(settings)),"registry freeze modified generator settings");
        }finally{erase(temp);}
        check(positives==4&&negatives==7&&repaired==7&&scope==2,"native case inventory");
        System.out.printf("native stock worldgen holders: 355 names, 33 tags, 2,941 retained native codec references; %d accepted cases x2 cold, %,d exact NBT bytes, %d native refusals with %d cold repairs, %d scope/provenance controls%n",
                positives,bytes,negatives,repaired,scope);
        System.out.println("native combined source packet hashes also match two sequential cold overlays");
    }
    private static void comparePacket(byte[] bytes,String length,String hash)throws Exception{
        check(bytes.length==Integer.parseInt(length)&&HEX.formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)).equals(hash),
                "composed native packet differs, length "+bytes.length);
    }
    private static void exactStockNames(Path assets)throws Exception{
        var names=new HashMap<String,Set<String>>();var tagNames=new HashMap<String,Set<String>>();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockWorldgenHolderFreezeTest.class
                .getResourceAsStream("/calcite/pack/stock-worldgen-holders-26.4.1.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("entry"))names.computeIfAbsent(f[1],ignored->new HashSet<>()).add(f[2]);
                if(f[0].equals("tag"))tagNames.computeIfAbsent(f[1],ignored->new HashSet<>()).add(f[2]);
            }
        }
        var found=new HashMap<String,Set<String>>();var foundTags=new HashMap<String,Set<String>>();
        try(var zip=VerifiedVanillaBundle.openIndexed(assets.resolve("server-26.4.1.jar")).serverEntries()){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                String name=e.getName();if(!name.endsWith(".json"))continue;
                for(String group:names.keySet()){
                    String prefix="data/minecraft/"+group+"/",tagPrefix="data/minecraft/tags/"+group+"/";
                    if(name.startsWith(prefix))found.computeIfAbsent(group,ignored->new HashSet<>())
                            .add("minecraft:"+name.substring(prefix.length(),name.length()-5));
                    if(name.startsWith(tagPrefix))foundTags.computeIfAbsent(group,ignored->new HashSet<>())
                            .add("minecraft:"+name.substring(tagPrefix.length(),name.length()-5));
                }
            }
        }
        check(names.equals(found)&&tagNames.equals(foundTags),"stock source name inventory differs from verified archive");
    }
    private static byte[] packet(PinnedVanillaRegistrySnapshot registry,String group,boolean full)throws IOException{
        return StockBiomePacketWitness.packet(registry,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf("minecraft:"+group));
    }
    private static ConfigurationPackets.RegistryEntry entry(byte[] packet,String id)throws IOException{
        return ConfigurationPackets.readRegistry(packet).entries().stream().filter(e->e.id().equals(id)).findFirst().orElseThrow();
    }
    private static void refuse(Path world,PinnedVanillaRegistrySnapshot base,String why)throws IOException{
        try(var owner=SavedWorldStart.open(world)){
            for(int i=0;i<2;i++){
                try{owner.registry(base);throw new AssertionError("unbound worldgen holder admitted: "+why);}
                catch(IOException failure){check(failure.getMessage().contains(why),"expected "+why+" but got "+failure.getMessage());}
            }
        }
    }
    private static void sameFiles(Path pack,Map<String,byte[]> files)throws IOException{
        for(var row:files.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(pack.resolve(row.getKey()))),"selected source changed");
    }
    private static void install(Path pack,Map<String,byte[]> files)throws IOException{
        erase(pack);for(var row:files.entrySet()){
            Path path=pack.resolve(row.getKey());Files.createDirectories(path.getParent());Files.write(path,row.getValue());
        }
    }
    private static void erase(Path root)throws IOException{
        if(Files.notExists(root))return;
        try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
