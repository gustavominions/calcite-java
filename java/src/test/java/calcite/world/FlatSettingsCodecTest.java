package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class FlatSettingsCodecTest {
    public static void main(String[] args)throws Exception {
        var json=new String[][]{
                {"{}","No key layers in MapLike[{}]"},
                {"{\"biome\":\"minecraft:desert\",\"lakes\":true}","No key layers in MapLike[{\"biome\":\"minecraft:desert\",\"lakes\":true}]"},
                {"{\"features\":\"yes\"}","No key layers in MapLike[{\"features\":\"yes\"}]; Not a boolean: \"yes\""},
                {"{\"layers\":[{\"block\":\"stone\"}]}","No key height in MapLike[{\"block\":\"stone\"}]"},
                {"{\"layers\":[{\"height\":2}]}","No key block in MapLike[{\"height\":2}]"},
                {"{\"layers\":[{}]}","No key height in MapLike[{}]; No key block in MapLike[{}]"},
                {"{\"layers\":[{\"block\":[\"stone\"],\"height\":\"tall\"}]}","Not a number: \"tall\"; Not a string: [\"stone\"]"},
                {"{\"layers\":[5]}","Not a JSON object: 5"},
                {"{\"layers\":{\"a\":1}}","Not a json array: {\"a\":1}"},
                {"[1]","Not a JSON object: [1]"}
        };
        var saved=new String[][]{
                {"{}","No key layers in MapLike[{}]"},
                {"{biome:\"minecraft:desert\",lakes:1b}","No key layers in MapLike[{biome:\"minecraft:desert\",lakes:1b}]"},
                {"{features:\"yes\"}","No key layers in MapLike[{features:\"yes\"}]; Not a number"},
                {"{layers:[{block:\"stone\"}]}","No key height in MapLike[{block:\"stone\"}]"},
                {"{layers:[{height:2}]}","No key block in MapLike[{height:2}]"},
                {"{layers:[{block:\"stone\",height:2},{height:3b}]}","No key block in MapLike[{height:3b}]"},
                {"{layers:[{}]}","No key height in MapLike[{}]; No key block in MapLike[{}]"},
                {"{layers:[{block:[\"stone\"],height:\"tall\"}]}","Not a number; Not a string"},
                {"{layers:[5]}","Not a map: 5"},
                {"{layers:[I;5]}","Not a map: 5"},
                {"{layers:{a:1}}","Not a list: {a:1}"},
                {"[1]","Not a map: [1]"}
        };
        for(var test:json)eq(test[1],join(FlatSettingsCodec.json(JsonReader.parseTree(test[0]))));
        for(var test:saved)eq(test[1],join(FlatSettingsCodec.saved(snbt(test[0]))));
        var partial=FlatSettingsCodec.json(JsonReader.parseTree("""
                {"biome":"minecraft:nope","layers":[{"block":"minecraft:nope","height":1},
                {"block":"stone","height":2},{"block":"dirt","height":4063}],"features":1}
                """));
        eq("Unknown registry key in ResourceKey[minecraft:root / minecraft:block]: minecraft:nope; Not a boolean: 1; Sum of layer heights is > 4064",join(partial));
        check(partial.unknownBiome()&&partial.settings().orElseThrow().layers().size()==2
                &&partial.settings().orElseThrow().biome().equals("minecraft:plains"),"partial settings lost");
        eq("Value 4065 outside of range [0:4064]; Not a valid resource location: Bad Non [a-z0-9/._-] character in path of location: minecraft:Bad",
                join(FlatSettingsCodec.saved(snbt("{layers:[{height:4065,block:Bad}]}"))));
        eq("Not a number: true; Not a string: 5",join(FlatSettingsCodec.json(JsonReader.parseTree("{\"layers\":[{\"height\":true,\"block\":5}]}"))));
        var valid=FlatWorldSettings.readSaved(snbt("{layers:[{height:2b,block:stone},{height:1s,block:dirt}],biome:desert,lakes:256,features:0b}"));
        check(valid.originalLayers().length==3&&valid.biome().equals("minecraft:desert")&&!valid.lakes()&&!valid.decorates(),
                "NBT byte heights and byteValue flags changed");
        var classic=FlatWorldSettings.read(JsonReader.parseTree("{\"layers\":[{\"height\":2,\"block\":\"stone\"}],\"biome\":\"plains\"}"));
        check(classic.originalLayers().length==2,"JSON height changed");
        var wrapped=FlatWorldSettings.read(JsonReader.parseTree("{\"layers\":[{\"height\":4294967297.9,\"block\":\"stone\"}],\"biome\":\"plains\"}"));
        check(wrapped.originalLayers().length==1,"Gson truncated low bits changed");
        if(System.getenv("CALCITE_TEST_SURFACE_ASSETS")!=null&&System.getenv("CALCITE_TEST_FEATURE_FACTS")!=null)
            savedWorld();
        System.out.println("flat settings codec: 22 native wording cases, partial settings, typed flags, range/identifier errors and numeric truncation");
    }

    private static void savedWorld()throws Exception{
        var root=Files.createTempDirectory("flat-settings-codec");
        try {
            SavedWorldStartTest.setUp(root);
            var settings=root.resolve("data/minecraft/world_gen_settings.dat");
            var surface=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
            var facts=Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS"));
            var center=new ChunkPos(80,80);
            var invalid=(CompoundTag)snbt("{layers:[{}],features:yes}");
            var original=replaceSettings(settings,invalid);
            var dir=root.resolve("dimensions/minecraft/overworld/region");
            byte[] prior=Files.readAllBytes(dir.resolve("r.0.0.mca"));
            try(var world=SavedWorldStart.open(root)){
                try {
                    world.stockGeneration("minecraft:overworld",surface,null,facts,null);
                    throw new AssertionError("malformed saved flat world accepted");
                }catch(IOException refused){
                    check(refused.getMessage().endsWith("No key height in MapLike[{}]; No key block in MapLike[{}]; Not a number"),refused.getMessage());
                }
            }
            check(Arrays.equals(Files.readAllBytes(settings),original)&&Arrays.equals(prior,Files.readAllBytes(dir.resolve("r.0.0.mca"))),
                    "invalid saved config rewrote world data");
            replaceSettings(settings,(CompoundTag)snbt("{layers:[{height:2b,block:stone},{height:1s,block:dirt}],biome:nope,lakes:256,features:0b}"));
            var ticks=SavedChunkTicks.stockOwner();
            var bounds=new SavedChunkFeed.Dimension(-64,24,true);
            try(var world=SavedWorldStart.open(root)){
                var generation=world.stockGeneration("minecraft:overworld",surface,null,facts,null);
                var cohort=generation.begin(center);
                while(cohort.advance()){}
                var columns=cohort.take().orElseThrow();
                var body=FreshStockLighting.finish(center,columns,true,ticks,0);
                var disk=world.openStockChunkStorage("minecraft:overworld",generation.settings(),ticks,FreshStockLighting::project);
                var stored=disk.publishIfAbsent(center,body,new AtomicBoolean(true)).orElseThrow();
                var full=SavedChunkFeed.decodeStock(stored.document(),bounds);
                var reg=VanillaWorldRegistries.v26_4_1();
                int stone=reg.blockStates().decode(new StringTag("minecraft:stone")),dirt=reg.blockStates().decode(new StringTag("minecraft:dirt"));
                check(full.world().block(0,-64,0)==stone&&full.world().block(0,-63,0)==stone&&full.world().block(0,-62,0)==dirt
                        &&full.world().block(0,-61,0)==0,"typed saved flat layer terrain");
                check(full.world().biome(0,-64,0)==reg.biomes().decode(new StringTag("minecraft:plains")),"unknown biome did not become plains");
                try(var region=AnvilRegionFile.openReadOnly(dir,center.regionX(),center.regionZ())){
                    var saved=ChunkNbtDocument.readFrom(region,center).orElseThrow();
                    check(Arrays.equals(saved.bytes(),stored.document().bytes()),"generated terrain lost on reopen");
                }
            }
            System.out.println("saved flat world: real gzip settings fail closed, valid fallback generated and reopened Anvil");
        }finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
    private static byte[] replaceSettings(Path path,CompoundTag next)throws Exception{
        Named named;
        try(var in=new GZIPInputStream(Files.newInputStream(path))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
        var root=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var values=new LinkedHashMap<>(((CompoundTag)root.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)values.get("dimensions")).children());
        var stem=new LinkedHashMap<>(((CompoundTag)dimensions.get("minecraft:overworld")).children());
        stem.put("generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",next)));
        dimensions.put("minecraft:overworld",new CompoundTag(stem));
        values.put("dimensions",new CompoundTag(dimensions));values.put("generate_structures",new ByteTag((byte)0));
        root.put("data",new CompoundTag(values));
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(root))));}
        return Files.readAllBytes(path);
    }
    private static Tag snbt(String text){return CommandSnbtPrefix.read(text,0).orElseThrow().value();}
    private static String join(FlatSettingsCodec.Read r){return String.join("; ",r.errors());}
    private static void eq(String expected,String actual){check(expected.equals(actual),actual+" != "+expected);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
}
