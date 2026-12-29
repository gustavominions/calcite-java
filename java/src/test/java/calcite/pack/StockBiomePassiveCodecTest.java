package calcite.pack;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native BIOME.NETWORK_CODEC and real existing stock saved-world registry owner. */
public final class StockBiomePassiveCodecTest {
    private static final String BIOMES="minecraft:worldgen/biome";
    private record Row(String name,byte[] json,byte[] nbt){}
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static void same(Row row,byte[] actual)throws Exception{
        if(!Arrays.equals(row.nbt(),actual))throw new AssertionError(row.name()+" native packet differs at "+Arrays.mismatch(row.nbt(),actual)
                +"; expected "+NbtCodec.readNetwork(row.nbt())+"; actual "+NbtCodec.readNetwork(actual));
    }
    private static SavedDimensions.Bindings bindings(){return new SavedDimensions.Bindings(id->false,Set.of(),new ArrayList<>());}
    private static OrdinaryRegistryCodec.Decoded decode(byte[] json,RegistrySnapshotOracle stock)throws Exception{
        return OrdinaryRegistryCodec.read("worldgen/biome",json,stock,bindings());
    }
    private static void refuse(RegistrySnapshotOracle stock,String attributes)throws Exception{
        String json="{\"has_precipitation\":true,\"temperature\":0.2,\"downfall\":0.2,\"effects\":{\"water_color\":0},\"attributes\":"+attributes+",\"carvers\":[],\"features\":[]}";
        try{var decoded=decode(json.getBytes(StandardCharsets.UTF_8),stock);check(decoded.error()!=null,"unsupported attribute accepted "+attributes);}
        catch(UnsupportedOperationException acceptedRefusal){}
    }
    public static void main(String[] args)throws Exception{
        var supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(supplied==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(supplied);var stock=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var oracle=new RegistrySnapshotOracle(stock);var rows=new ArrayList<Row>();var hex=HexFormat.of();
        try(var in=StockBiomePassiveCodecTest.class.getResourceAsStream("/calcite/pack/stock-biome-passive-native.tsv")){
            if(in==null)throw new AssertionError("native biome codec witness missing");
            var reader=new java.io.BufferedReader(new java.io.InputStreamReader(in,StandardCharsets.UTF_8));
            for(String line;(line=reader.readLine())!=null;){var fields=line.split("\\t");rows.add(new Row(fields[0],hex.parseHex(fields[1]),hex.parseHex(fields[2])));}
        }
        check(rows.size()==5,"five native codec rows");
        for(Row row:rows){var result=decode(row.json(),oracle);check(result.error()==null,row.name()+" refused: "+result.error());same(row,result.packet());}
        refuse(oracle,"{\"visual/star_brightness\":1.1}");
        refuse(oracle,"{\"visual/fog_end_distance\":-1}");
        refuse(oracle,"{\"visual/moon_phase\":\"new_moon\"}");
        refuse(oracle,"{\"visual/sun_angle\":-361}");
        refuse(oracle,"{\"visual/cloud_color\":[0,0,1]}");
        refuse(oracle,"{\"gameplay/water_evaporates\":true}");
        refuse(oracle,"{\"gameplay/sky_light_level\":5}");
        refuse(oracle,"{\"visual/star_angle\":{\"modifier\":\"add\",\"argument\":5}}");
        refuse(oracle,"{\"visual/fog_color\":\"#123456\",\"minecraft:visual/fog_color\":\"#123456\"}");
        var temp=Files.createTempDirectory("stock-biome-passive");var world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var pack=Files.createDirectories(world.resolve("datapacks/passive/data/minecraft/worldgen/biome"));
            Files.writeString(world.resolve("datapacks/passive/pack.mcmeta"),"{\"pack\":{\"description\":\"passive biome colors\",\"min_format\":129,\"max_format\":129}}");
            var names=List.of("plains","desert","forest","badlands","cherry_grove");
            for(int i=0;i<rows.size();i++)Files.write(pack.resolve(names.get(i)+".json"),rows.get(i).json());
            int slot=PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(BIOMES);
            var stockPacket=StockBiomePacketWitness.packet(stock,true,slot);
            byte[] first=null;long bytes=0;
            for(int turn=0;turn<2;turn++)try(var save=SavedWorldStart.open(world)){
                check(save.dataPacks().enabled().contains("file/passive"),"saved world omitted passive pack");
                var loaded=save.registry(stock);var complete=ConfigurationPackets.readRegistry(StockBiomePacketWitness.packet(loaded,true,slot));
                var compact=ConfigurationPackets.readRegistry(StockBiomePacketWitness.packet(loaded,false,slot));
                check(complete.entries().size()==68&&compact.entries().size()==68,"stock biome registry size changed");
                for(int i=0;i<names.size();i++){
                    var row=rows.get(i);String id="minecraft:"+names.get(i);
                    var full=complete.entries().stream().filter(e->e.id().equals(id)).findFirst().orElseThrow();
                    var small=compact.entries().stream().filter(e->e.id().equals(id)).findFirst().orElseThrow();
                    same(row,NbtCodec.writeNetwork(full.data()));same(row,NbtCodec.writeNetwork(small.data()));
                    if(turn==0)bytes+=row.nbt().length;
                }
                check(compact.entries().stream().filter(e->e.data()!=null).count()==5,"untouched stock entries changed compact provenance");
                byte[] now=StockBiomePacketWitness.packet(loaded,true,slot);
                if(turn==0)first=now;else check(Arrays.equals(first,now),"cold owner registry bytes changed");
            }
            check(Arrays.equals(stockPacket,StockBiomePacketWitness.packet(stock,true,slot)),"pristine snapshot mutated");
            for(int i=0;i<rows.size();i++)check(Arrays.equals(rows.get(i).json(),Files.readAllBytes(pack.resolve(names.get(i)+".json"))),"input pack modified");
            System.out.println("native passive biome network codec: 5 rows, "+bytes+" exact NBT bytes; full/compact actual registry, two cold saved-world owners, 9 refusal controls");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
