package calcite.pack;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native visual ornament metadata and actual fixed existing stock holder identity. */
public final class StockOrnamentRegistryProjectionTest {
    private record Row(String name,String group,byte[] json,byte[] nbt,String error){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void same(Row row,byte[] got)throws Exception{
        if(!Arrays.equals(row.nbt(),got))throw new AssertionError(row.name()+" differs at "+Arrays.mismatch(row.nbt(),got)
                +"; native "+NbtCodec.readNetwork(row.nbt())+"; actual "+NbtCodec.readNetwork(got));
    }
    private static OrdinaryRegistryCodec.Decoded decode(Row row,RegistrySnapshotOracle stock)throws Exception{
        return OrdinaryRegistryCodec.read(row.group(),row.json(),stock,new SavedDimensions.Bindings(id->false,Set.of(),new ArrayList<>()));
    }
    private static void refuse(RegistrySnapshotOracle stock,String label)throws Exception{
        String json="{\"palette_id\":\"iron\",\"description\":"+label+"}";
        try{var got=decode(new Row("refusal","trim_material",json.getBytes(StandardCharsets.UTF_8),null,null),stock);check(got.error()!=null,"unsupported visual label admitted");}
        catch(UnsupportedOperationException expected){}
    }
    private static byte[] trimHolderBytes()throws Exception{
        var items=ScalarItemStacks.builtin();
        int item=java.util.stream.IntStream.range(0,items.itemCount()).filter(i->items.item(i).key().equals("minecraft:iron_chestplate")).findFirst().orElseThrow();
        var material=StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.MATERIAL,"minecraft:iron");
        var pattern=StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.PATTERN,"minecraft:coast");
        var trim=new StockItemOrnaments.Trim(material,pattern);
        var original=new ScalarItemStacks.Stack(item,1,List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.TRIM,trim)));
        // The live clientbound stock projection can carry the two named holders
        // on real stock armor. The old basic/detached guest ingress remains refused.
        try{items.slotCodec().write(new PacketWriter(),original);throw new AssertionError("basic trim slot authority broadened");}
        catch(ProtocolException expected){}
        try{items.writeCreative((short)36,original);throw new AssertionError("creative trim authority broadened");}
        catch(ProtocolException expected){}
        var saved=calcite.world.StockItemData.toSavedPlay(original);
        check(calcite.world.StockItemData.fromSavedPlay(saved).status()==calcite.world.StockItemData.Read.DecodedStatus.UNSUPPORTED,
                "supplied NBT trim authority broadened");
        var live=new PacketWriter();items.stockMapCodec().write(live,original);
        var codec=items.stockModelCodec();var w=new PacketWriter();codec.write(w,original);byte[] body=w.toByteArray();
        check(Arrays.equals(body,live.toByteArray()),"selected named clientbound trim differs from existing stock-model encoding");
        var reader=new PacketReader(body);var actual=codec.read(reader);reader.finish();
        check(trim.equals(items.effective(actual,ScalarItemStacks.Component.TRIM)),"stock trim holder lost its exact named identity");
        return body;
    }
    private static ConfigurationPackets.RegistryData registry(PinnedVanillaRegistrySnapshot owner,String group,boolean full)throws Exception{
        return ConfigurationPackets.readRegistry(StockBiomePacketWitness.packet(owner,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(group)));
    }
    private static Tag entry(ConfigurationPackets.RegistryData packet,String id){return packet.entries().stream().filter(e->e.id().equals(id)).findFirst().orElseThrow().data();}
    public static void main(String[] args)throws Exception{
        var config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var base=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var oracle=new RegistrySnapshotOracle(base);
        var rows=new LinkedHashMap<String,Row>();var hex=HexFormat.of();
        try(var in=StockOrnamentRegistryProjectionTest.class.getResourceAsStream("/calcite/pack/stock-ornament-registry-native.tsv")){
            if(in==null)throw new AssertionError("missing native ornament vectors");
            var reader=new java.io.BufferedReader(new java.io.InputStreamReader(in,StandardCharsets.UTF_8));
            for(String line;(line=reader.readLine())!=null;){var f=line.split("\\t");rows.put(f[0],new Row(f[0],f[1],hex.parseHex(f[2]),f[3].equals("-")?null:hex.parseHex(f[3]),f[4].equals("-")?null:new String(hex.parseHex(f[4]),StandardCharsets.UTF_8)));}
        }
        int bytes=0,errors=0;
        for(Row row:rows.values()){
            var decoded=decode(row,oracle);
            if(row.error()==null){check(decoded.error()==null,row.name()+" refused "+decoded.error());same(row,decoded.packet());bytes+=row.nbt().length;}
            else{check(decoded.error().equals("java.lang.IllegalStateException: "+row.error()),"incorrect native missing-field diagnostic");errors++;}
        }
        check(rows.size()==10&&errors==2,"native witness row count");
        refuse(oracle,"{\"selector\":\"@a\"}");
        refuse(oracle,"{\"text\":\"label\",\"click_event\":{\"action\":\"copy_to_clipboard\",\"value\":\"label\"}}");
        refuse(oracle,"{\"text\":\"label\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"label\"}}");
        refuse(oracle,"{\"player\":\"Sample\"}");
        refuse(oracle,"{\"translate\":\"fixture\",\"with\":[0.25]}");
        byte[] holder=trimHolderBytes();
        var names=Map.of("pattern-default","coast","pattern-decal","bolt","pattern-typed-label","ward",
                "material-plain","iron","material-sprite","resin","material-scalars","amethyst","painting-label","kebab");
        var temp=Files.createTempDirectory("stock-ornament-registry");var world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var pack=Files.createDirectories(world.resolve("datapacks/ornaments/data/minecraft"));
            Files.writeString(world.resolve("datapacks/ornaments/pack.mcmeta"),"{\"pack\":{\"description\":\"ornament visuals\",\"min_format\":129,\"max_format\":129}}");
            for(var n:names.entrySet()){
                Row row=rows.get(n.getKey());Files.write(Files.createDirectories(pack.resolve(row.group())).resolve(n.getValue()+".json"),row.json());
            }
            Map<String,byte[]> before=new HashMap<>();long compared=0;
            var settings=world.resolve("data/minecraft/world_gen_settings.dat");byte[] priorSettings=Files.readAllBytes(settings);
            for(int turn=0;turn<2;turn++)try(var save=SavedWorldStart.open(world)){
                var owner=save.registry(base);
                for(String group:List.of("trim_pattern","trim_material","painting_variant")){
                    String id="minecraft:"+group;
                    check(owner.entryNamesById(id).equals(base.entryNamesById(id)),"existing holder IDs remapped: "+id);
                    long expected=names.keySet().stream().filter(n->rows.get(n).group().equals(group)).count();
                    for(boolean full:List.of(false,true)){
                        var packet=registry(owner,id,full);
                        for(var n:names.entrySet()){
                            Row row=rows.get(n.getKey());if(!row.group().equals(group))continue;
                            same(row,NbtCodec.writeNetwork(entry(packet,"minecraft:"+n.getValue())));compared+=row.nbt().length;
                        }
                        if(!full)check(packet.entries().stream().filter(e->e.data()!=null).count()==expected,"unrelated compact holder changed");
                        String key=id+full;byte[] raw=StockBiomePacketWitness.packet(owner,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(id));
                        if(turn==0)before.put(key,raw);else check(Arrays.equals(before.get(key),raw),"cold packet changed: "+key);
                    }
                }
                for(String name:base.entryNamesById("minecraft:trim_pattern"))check(owner.networkId("minecraft:trim_pattern",name).orElseThrow()==StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.PATTERN,name).index(),"trim pattern item ordinal mismatch");
                for(String name:base.entryNamesById("minecraft:trim_material"))check(owner.networkId("minecraft:trim_material",name).orElseThrow()==StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.MATERIAL,name).index(),"trim material item ordinal mismatch");
                check(Arrays.equals(holder,trimHolderBytes()),"stock item holder body changed");
            }
            for(var n:names.entrySet()){Row row=rows.get(n.getKey());check(Arrays.equals(row.json(),Files.readAllBytes(pack.resolve(row.group()).resolve(n.getValue()+".json"))),"local source rewritten");}
            check(Arrays.equals(priorSettings,Files.readAllBytes(settings)),"world generator settings changed");
            // A new, otherwise well-formed trim holder must not change item IDs.
            var foreign=Files.createDirectories(world.resolve("datapacks/ornaments/data/fixture/trim_pattern")).resolve("new.json");
            byte[] input=rows.get("pattern-default").json();Files.write(foreign,input);
            try(var save=SavedWorldStart.open(world)){
                try{save.registry(base);throw new AssertionError("new trim registry ID admitted");}
                catch(IOException expected){check(expected.getMessage().contains("new ornament registry ID is unsupported"),expected.toString());}
            }
            check(Arrays.equals(input,Files.readAllBytes(foreign)),"refused input modified");
            System.out.println("native passive ornament/label codec: 8 exact rows, "+bytes+" NBT bytes, 2 exact diagnostics, "+compared+" full/compact cold bytes, all 29 stock trim holder IDs and "+holder.length+" detached item packet bytes preserved, 6 scope refusals");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
