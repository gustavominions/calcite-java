package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.world.ChunkPos;
import calcite.world.ClimateBiomeSource;
import calcite.world.ClimateRouter;
import calcite.world.VanillaWorldRegistries;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Independent original Calx and Mojang results through the real framed adapter. */
public final class BiomesOracleTest {
    private static final String SEED="1742579012355789543";
    private static final int[] POINTS={-400,-16,15,0,0,0,64,79,-33,10009,-127,-212,-21023,32,42055};
    private static final Map<String,String> GOLD=Map.of(
            "minecraft:overworld","34cc30603252c039f606959a2bd48f7978cc41b2142753c9e4690fc6994a9325",
            "minecraft:large_biomes","99a12277b9abd81c8eb1a08225514b03b28b4fa85719c634d9603acbc6bba12a",
            "minecraft:nether","c58738fa262feebb958638e432df29e20df929f87205e93e08b3e4b319a4e175",
            "minecraft:end","5e6c7411ca88b1b4a613c334f633e4d96ec00b7a5fb1c537d9d53659302efef3");

    public static void main(String[] args) throws Exception {
        var blob=ByteBuffer.allocate(2*POINTS.length*4);
        for(int iteration=0;iteration<2;iteration++) for(int c:POINTS) blob.putInt(c);
        for(var sample:GOLD.entrySet()) {
            String setting=sample.getKey();
            Map<String, Object> source=setting.endsWith(":end")?Map.of("type","minecraft:the_end"):
                    Map.of("type","minecraft:multi_noise","preset",setting.endsWith(":nether")?setting:"minecraft:overworld");
            Map<String,Object> input=Map.of("settings",setting,"seed",SEED,"source",source,"cached",true,
                    "ops",List.of(List.of("climate",5),List.of("points",5),List.of("chunk",-5,3,-64,16)));
            var result=run(input,blob.array());
            var output=new TreeMap<>(Json.object(result.header().get("output")));
            require(digest(output,result.blobs().getFirst()).equals(sample.getValue()),"exact climate transcript "+setting);

            var resolver=ClimateBiomeSource.read(source).resolver(new ClimateRouter(setting,Long.parseLong(SEED)));
            var palette=resolver.quartPalettes(new ChunkPos(-5,3),-64,16).getFirst();
            var names=(List<?>)output.get("biomes");
            var raw=ByteBuffer.wrap(result.blobs().getFirst());
            raw.position(5*6*8+5*4);
            var registry=VanillaWorldRegistries.v26_4_1().biomes();
            for(int x=0;x<4;x++) for(int y=0;y<4;y++) for(int z=0;z<4;z++) {
                int expected=registry.decode(new NbtCodec.StringTag((String)names.get(raw.getInt())));
                require(palette.get(x,y,z)==expected,"exact numeric biome palette layout");
            }
        }
        var invalid=Json.object(Json.parse("""
                {"seed":"0","settings":"minecraft:overworld","cached":false,"ops":[["points",1]],
                 "source":{"type":"minecraft:multi_noise","biomes":[{"biome":"minecraft:plains","parameters":{
                  "temperature":0,"humidity":0,"continentalness":0,"erosion":0,"depth":0,"weirdness":[0.0,-0.0],"offset":0}}]}}
                """));
        var result=run(invalid,new byte[12]);
        require(Json.object(result.header().get("output")).equals(Map.of("invalid",true)) && result.blobs().isEmpty(),
                "signed zero is significant to the climate codec");
        require(Json.parse("-0").equals(0L) && Json.stringify(Json.parse("-0.00")).equals("-0.0"),
                "signed zero decimals round-trip without changing integer semantics");
        System.out.println("BiomesOracleTest: four exact climate and quart palette fixtures, plus framed signed-zero rejection");
    }

    private static Main.Frame run(Map<String,Object> input,byte[] bytes) throws Exception {
        var request=new ByteArrayOutputStream();
        var messages=new DataOutputStream(request);
        Main.emit(messages,Map.of("type","hello","protocol",1),List.of());
        Main.emit(messages,Map.of("type","run","id",12,"probe","biomes","input",input),List.of(bytes));
        Main.emit(messages,Map.of("type","bye"),List.of());
        var replies=new ByteArrayOutputStream();
        Main.run(new DataInputStream(new ByteArrayInputStream(request.toByteArray())),new DataOutputStream(replies),false);
        var stream=new DataInputStream(new ByteArrayInputStream(replies.toByteArray()));
        require(Long.valueOf(1).equals(Json.object(Main.read(stream).header().get("probes")).get("biomes")),"advertised probe");
        var result=Main.read(stream);
        require(result.header().get("status").equals("ok"),"framed biome reply "+result.header());
        require(Main.read(stream).header().get("type").equals("bye") && Main.read(stream)==null,"complete biome exchange");
        return result;
    }

    private static String digest(Map<String,Object> output,byte[] data) throws Exception {
        var d=MessageDigest.getInstance("SHA-256");
        d.update(Json.stringify(output).getBytes(StandardCharsets.UTF_8));
        d.update(ByteBuffer.allocate(8).putLong(data.length).array());
        return HexFormat.of().formatHex(d.digest(data));
    }

    private static void require(boolean pass,String label) { if (!pass) throw new AssertionError(label); }
}
