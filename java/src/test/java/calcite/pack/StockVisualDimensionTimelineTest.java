package calcite.pack;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Passive dimension/timeline codecs and previously admitted local saved-world registry IDs. */
public final class StockVisualDimensionTimelineTest {
    private record Row(String name,String group,byte[] json,byte[] nbt,String error){}
    private static final String DIM="minecraft:dimension_type",TIMELINE="minecraft:timeline";
    private static final String DBASE="""
            {"has_skylight":true,"has_ceiling":true,"has_ender_dragon_fight":false,"coordinate_scale":1,"min_y":-64,"height":384,"logical_height":384,"infiniburn":"minecraft:bedrock","ambient_light":0,"monster_spawn_light_level":0,"monster_spawn_block_light_limit":0,"default_clock":"minecraft:overworld"}
            """;
    private static final String TBASE="""
            {"clock":"minecraft:overworld","period_ticks":100,"time_markers":{"fixture:phase":{"ticks":50,"show_in_commands":true}}}
            """;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void same(Row row,byte[] actual)throws Exception{
        if(!Arrays.equals(row.nbt(),actual))throw new AssertionError(row.name()+" differs at "+Arrays.mismatch(row.nbt(),actual)
                +"; native "+NbtCodec.readNetwork(row.nbt())+"; Java "+NbtCodec.readNetwork(actual));
    }
    private static OrdinaryRegistryCodec.Decoded decode(Row row,RegistrySnapshotOracle stock)throws Exception{
        return OrdinaryRegistryCodec.read(row.group(),row.json(),stock,new SavedDimensions.Bindings(id->false,Set.of("minecraft:bedrock"),new ArrayList<>()));
    }
    private static void refuse(RegistrySnapshotOracle stock,String group,String json)throws Exception{
        try{check(decode(new Row("refusal",group,json.getBytes(StandardCharsets.UTF_8),null,null),stock).error()!=null,"unsupported registry data admitted: "+json);}
        catch(UnsupportedOperationException refused){}
    }
    private static String dim(String attrs){return DBASE.trim().substring(0,DBASE.trim().length()-1)+",\"attributes\":"+attrs+"}";}
    private static String timeline(String tracks){return "{\"clock\":\"minecraft:overworld\",\"tracks\":"+tracks+"}";}
    private static ConfigurationPackets.RegistryData registry(PinnedVanillaRegistrySnapshot snapshot,String group,boolean full)throws Exception{
        return ConfigurationPackets.readRegistry(StockBiomePacketWitness.packet(snapshot,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(group)));
    }
    private static Tag data(ConfigurationPackets.RegistryData packet,String id){return packet.entries().stream().filter(e->e.id().equals(id)).findFirst().orElseThrow().data();}
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var stock=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var oracle=new RegistrySnapshotOracle(stock);var rows=new LinkedHashMap<String,Row>();var hex=HexFormat.of();
        try(var in=StockVisualDimensionTimelineTest.class.getResourceAsStream("/calcite/pack/stock-visual-dimension-timeline-native.tsv")){
            if(in==null)throw new AssertionError("missing native passive registry vectors");
            var reader=new java.io.BufferedReader(new java.io.InputStreamReader(in,StandardCharsets.UTF_8));
            for(String line;(line=reader.readLine())!=null;){var f=line.split("\\t");rows.put(f[0],new Row(f[0],f[1],hex.parseHex(f[2]),f[3].equals("-")?null:hex.parseHex(f[3]),f[4].equals("-")?null:new String(hex.parseHex(f[4]),StandardCharsets.UTF_8)));}
        }
        check(rows.size()==10,"ten native rows");
        int bytes=0,invalid=0;
        for(Row row:rows.values()){
            var got=decode(row,oracle);
            if(row.error()==null){check(got.error()==null,row.name()+" refused: "+got.error());same(row,got.packet());bytes+=row.nbt().length;}
            else{check(got.error()!=null,row.name()+" accepted");String reason=got.error().substring("java.lang.IllegalStateException: ".length());
                check(row.error().contains(reason),row.name()+" differing rejection: "+got.error()+" / "+row.error());invalid++;}
        }
        for(String key:List.of("gameplay/sky_light_level","gameplay/water_evaporates","visual/moon_phase","visual/sun_angle")){
            refuse(oracle,"dimension_type",dim("{\""+key+"\":0}"));
            refuse(oracle,"timeline",timeline("{\""+key+"\":{\"keyframes\":[{\"ticks\":0,\"value\":0}]}}"));
        }
        refuse(oracle,"dimension_type",dim("{\"visual/star_brightness\":2}"));
        refuse(oracle,"timeline",timeline("{\"visual/fog_color\":{\"modifier\":\"add\",\"keyframes\":[{\"ticks\":0,\"value\":0}]}}"));
        refuse(oracle,"timeline",timeline("{\"visual/fog_color\":{\"keyframes\":[]}}"));
        refuse(oracle,"timeline",timeline("{\"visual/fog_color\":{\"keyframes\":[{\"ticks\":0,\"value\":0}],\"ease\":{\"cubic_bezier\":[0,0,2,1]}}}"));
        refuse(oracle,"timeline",timeline("{\"visual/fog_color\":{\"keyframes\":[{\"ticks\":0,\"value\":0}]},\"minecraft:visual/fog_color\":{\"keyframes\":[{\"ticks\":0,\"value\":1}]}}"));
        var temp=Files.createTempDirectory("stock-visual-dimension-timeline");var world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            var root=Files.createDirectories(world.resolve("datapacks/preview/data/fixture"));
            Files.writeString(world.resolve("datapacks/preview/pack.mcmeta"),"{\"pack\":{\"description\":\"passive preview\",\"min_format\":129,\"max_format\":129}}");
            var df=Files.createDirectories(root.resolve("dimension_type")).resolve("preview.json");
            var tf=Files.createDirectories(root.resolve("timeline")).resolve("visual.json");
            Files.writeString(df,DBASE);Files.writeString(tf,TBASE);
            var baseRealms=new ArrayList<String>();var ids=new HashMap<String,Integer>();
            try(var save=SavedWorldStart.open(world)){
                var admitted=save.registry(stock);
                ids.put(DIM,admitted.networkId(DIM,"fixture:preview").orElseThrow());
                ids.put(TIMELINE,admitted.networkId(TIMELINE,"fixture:visual").orElseThrow());
                baseRealms.addAll(save.realms().stream().map(Object::toString).toList());
                check(((CompoundTag)data(registry(admitted,DIM,true),"fixture:preview")).children().get("attributes")==null,"prior attributes unexpectedly set");
                check(((CompoundTag)data(registry(admitted,TIMELINE,true),"fixture:visual")).children().get("tracks")==null,"prior tracks unexpectedly set");
            }
            // Only modify two existing local data files; prior registry IDs/bounds/world names stay admitted unchanged.
            Row d=rows.get("dimension-passive"),t=rows.get("timeline-rgb-argb");
            Files.write(df,d.json());Files.write(tf,t.json());
            var settings=world.resolve("data/minecraft/world_gen_settings.dat");byte[] originalSettings=Files.readAllBytes(settings);
            Map<String,byte[]> before=new HashMap<>();
            for(int turn=0;turn<2;turn++)try(var save=SavedWorldStart.open(world)){
                var projected=save.registry(stock);
                check(save.realms().stream().map(Object::toString).toList().equals(baseRealms),"actual dimension roster changed");
                check(projected.networkId(DIM,"fixture:preview").orElseThrow()==ids.get(DIM)&&projected.networkId(TIMELINE,"fixture:visual").orElseThrow()==ids.get(TIMELINE),"previously admitted registry IDs changed");
                for(boolean full:List.of(true,false)){
                    for(var entry:List.of(Map.entry(DIM,d),Map.entry(TIMELINE,t))){
                        String group=entry.getKey();var row=entry.getValue();String name=group.equals(DIM)?"fixture:preview":"fixture:visual";
                        var packet=registry(projected,group,full);check(packet.entries().size()==stock.entryCount(group)+1,"unexpected registry size");
                        same(row,NbtCodec.writeNetwork(data(packet,name)));
                        if(!full)check(packet.entries().stream().filter(e->e.data()!=null).count()==1,"unrelated compact registry data changed");
                        String key=group+full;byte[] raw=StockBiomePacketWitness.packet(projected,full,PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(group));
                        if(turn==0)before.put(key,raw);else check(Arrays.equals(before.get(key),raw),"cold registry bytes changed "+key);
                    }
                }
            }
            check(Arrays.equals(originalSettings,Files.readAllBytes(settings))&&Arrays.equals(d.json(),Files.readAllBytes(df))&&Arrays.equals(t.json(),Files.readAllBytes(tf)),"world settings or pack input changed");
            System.out.println("native passive dimension/timeline: "+bytes+" exact bytes, six native positives, "+invalid+" native error reasons; previously admitted IDs, two cold opens, full/compact "+((d.nbt().length+t.nbt().length)*4)+" exact bytes, 13 scope refusals");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
