package calcite.pack;

import calcite.wire.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native stock instrument data; only passive descriptions may be replaced. */
public final class StockInstrumentLabelsTest {
    private static final String GROUP="minecraft:instrument";
    private record Row(String id,byte[] json,byte[] nativeValue,boolean valid){}
    private static List<Row> rows()throws IOException{
        var out=new ArrayList<Row>();var hex=HexFormat.of();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockInstrumentLabelsTest.class
                .getResourceAsStream("stock-instrument-labels-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);out.add(new Row(f[1],hex.parseHex(f[2]),hex.parseHex(f[3]),f[0].equals("entry")));
            }
        }
        return out;
    }
    private static String shortId(String id){return id.substring(id.indexOf(':')+1);}
    private static void erase(Path path)throws IOException{
        if(Files.exists(path))try(var paths=Files.walk(path)){
            for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }
    }
    private static byte[] packet(PinnedVanillaRegistrySnapshot snapshot,boolean full)throws IOException{
        return StockBiomePacketWitness.packet(snapshot,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(GROUP));
    }
    private static void unchanged(PinnedVanillaRegistrySnapshot stock,PinnedVanillaRegistrySnapshot bound)throws IOException{
        check(stock.entryNamesById(GROUP).equals(bound.entryNamesById(GROUP)),"instrument ID order changed");
        check(Arrays.equals(stock.tagPacket(),bound.tagPacket()),"unmodified tag packet changed");
        for(int i=0;i<PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.size();i++){
            if(PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.get(i).equals(GROUP))continue;
            for(boolean full:List.of(true,false))check(Arrays.equals(StockBiomePacketWitness.packet(stock,full,i),
                    StockBiomePacketWitness.packet(bound,full,i)),"unrelated registry changed");
        }
    }
    public static void main(String[] args)throws Exception{
        String setting=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(setting==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(setting);var stock=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rows=rows();var accepted=new LinkedHashMap<String,Row>();int nativeBytes=0,diagnostics=0,compared=0;
        for(var row:rows){
            var decoded=OrdinaryRegistryCodec.readStockInstrument(row.json);
            if(row.valid){
                check(decoded.error()==null&&Arrays.equals(row.nativeValue,decoded.packet()),"native bytes "+row.id);
                accepted.put(row.id,row);nativeBytes+=decoded.packet().length;
            }else{
                String reason=new String(row.nativeValue,StandardCharsets.UTF_8);
                check(("java.lang.IllegalStateException: "+reason).equals(decoded.error()),"native error "+row.id+": "+decoded.error());
                diagnostics++;
            }
        }
        check(accepted.size()==8&&diagnostics==4,"native stock instrument case inventory");
        var temp=Files.createTempDirectory("stock-instrument-labels");var world=temp.resolve("world");
        int refusals=0;
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var pack=world.resolve("datapacks/labels");var files=pack.resolve("data/minecraft/instrument");Files.createDirectories(files);
            var meta=pack.resolve("pack.mcmeta");
            var metadata="{\"pack\":{\"description\":\"authored instrument descriptions\",\"min_format\":129,\"max_format\":129}}";
            Files.writeString(meta,metadata);
            var settings=world.resolve("data/minecraft/world_gen_settings.dat");byte[] before=Files.readAllBytes(settings);
            for(var row:accepted.values())Files.write(files.resolve(shortId(row.id)+".json"),row.json);
            byte[] goodFull=null,goodCompact=null;PinnedVanillaRegistrySnapshot derived=null;
            for(int cold=0;cold<2;cold++)try(var saved=SavedWorldStart.open(world)){
                var bound=saved.registry(stock);unchanged(stock,bound);
                for(boolean full:List.of(false,true)){
                    var p=packet(bound,full);var entries=ConfigurationPackets.readRegistry(p).entries();
                    check(entries.size()==8,"eight named instruments");
                    for(var entry:entries){
                        var row=accepted.get(entry.id());
                        var nbt=NbtCodec.writeNetwork(entry.data());
                        check(Arrays.equals(row.nativeValue,nbt),"physical native field bytes "+entry.id());
                        check(bound.networkId(GROUP,entry.id()).orElseThrow()==
                                StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,entry.id()).index(),"named item ordinal changed");
                        compared+=nbt.length;
                    }
                }
                if(cold==0){goodFull=packet(bound,true);goodCompact=packet(bound,false);derived=bound;}
                else check(Arrays.equals(goodFull,packet(bound,true))&&Arrays.equals(goodCompact,packet(bound,false)),"cold registry bytes changed");
            }
            // Refuse passive labels when the source stock capture isn't pristine.
            try(var saved=SavedWorldStart.open(world)){
                expectRefusal(saved,Objects.requireNonNull(derived),"pristine verified stock");
            }refusals++;
            var selected=accepted.get("minecraft:admire_goat_horn");
            var selectedPath=files.resolve("admire_goat_horn.json");var json=new String(selected.json,StandardCharsets.UTF_8);
            String[] changed={json.replace("sound.4","sound.5"),json.replace("\"use_duration\":7.0","\"use_duration\":8.0"),
                    json.replace("\"range\":256.0","\"range\":128.0"),json.replace("\"durability_damage\":0","\"durability_damage\":1")};
            for(String changedJson:changed){
                check(!json.equals(changedJson),"test changed no input");
                Files.writeString(selectedPath,changedJson);
                try(var saved=SavedWorldStart.open(world)){expectRefusal(saved,stock,"sound, duration, range and durability are pinned");}
                check(Files.readString(selectedPath).equals(changedJson),"refused source mutated");
                Files.write(selectedPath,selected.json);refusals++;
            }
            Path foreign=Files.createDirectories(pack.resolve("data/fixture/instrument")).resolve("new.json");
            Files.write(foreign,selected.json);
            try(var saved=SavedWorldStart.open(world)){expectRefusal(saved,stock,"new ornament registry ID is unsupported");}
            Files.delete(foreign);refusals++;
            Files.delete(selectedPath);
            Files.writeString(meta,metadata.substring(0,metadata.length()-1)+",\"filter\":{\"block\":[{\"namespace\":\"minecraft\",\"path\":\"instrument/admire_goat_horn.json\"}]}}");
            try(var saved=SavedWorldStart.open(world)){expectRefusal(saved,stock,"filtered synchronized registry entry is unsupported");}
            Files.writeString(meta,metadata);Files.write(selectedPath,selected.json);refusals++;
            try(var saved=SavedWorldStart.open(world)){
                var bound=saved.registry(stock);check(Arrays.equals(goodFull,packet(bound,true))&&Arrays.equals(goodCompact,packet(bound,false)),
                        "refused inputs poisoned the recovered registry");
            }
            for(var row:accepted.values())check(Arrays.equals(row.json,Files.readAllBytes(files.resolve(shortId(row.id)+".json"))),"pack byte changes");
            check(Arrays.equals(before,Files.readAllBytes(settings)),"worldgen settings changed");
        }finally{erase(temp);}
        check(refusals==7,"seven stock authority refusals");
        System.out.printf("native instrument labels: 8 stock entries, %d exact NBT bytes, 4 exact codec errors, %d physical full/compact bytes across 2 cold starts, %d scope refusals and repair%n",
                nativeBytes,compared,refusals);
    }
    private static void expectRefusal(SavedWorldStart saved,PinnedVanillaRegistrySnapshot base,String reason)throws IOException{
        try{saved.registry(base);throw new AssertionError("instrument authority widened: "+reason);}
        catch(IOException e){check(e.getMessage().contains(reason),e.toString());}
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
