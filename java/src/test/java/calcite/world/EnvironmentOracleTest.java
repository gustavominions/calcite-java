package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class EnvironmentOracleTest {
    public static void main(String[] args) throws IOException {
        shorthandAlphaAndPeriodicClock();
        unpackedColorAndWeather();
        authenticBundleIsExplicit();
        if (args.length == 1) smokeBundle(Path.of(args[0]));
    }

    private static void shorthandAlphaAndPeriodicClock() {
        String name = "minecraft:visual/moon_angle";
        var track = Map.of("clock","minecraft:overworld","period_ticks",10,"tracks",Map.of(name,
                Map.of("modifier","alpha_blend","ease","linear","keyframes",List.of(
                        Map.of("ticks",0,"value",10.0f),
                        Map.of("ticks",4,"value",Map.of("value",0.0f,"alpha",0.5f))))));
        var sampler = EnvironmentAttributes.compile(name,Map.of(name,2.0f),
                List.of(track),false,"minecraft:overworld"::equals);
        same(10.0f,sampler.at(0,1,1).number());
        // The argument value and alpha independently interpolate.
        same(4.25f,sampler.at(2,0,0).number());
        same(1.0f,sampler.at(4,0,0).number());
        same(4.25f,sampler.at(-3,0,0).number());
        same(4.25f,sampler.at(Long.MIN_VALUE,0,0).number());
        var curve=EnvironmentEasing.parse(Map.of("cubic_bezier",List.of(0,0,1,1)));
        same(0.5f,curve.at(0.5f));
        rejects(() -> EnvironmentEasing.parse(Map.of("cubic_bezier",List.of(-1,0,1,1))));
        rejects(() -> EnvironmentAttributes.compile(name,Map.of(),List.of(track),false,id -> false));
    }

    private static void unpackedColorAndWeather() {
        String sky = "minecraft:visual/sky_color";
        var color = EnvironmentAttributes.compile(sky,Map.of(sky,"#ff8000"),List.of(),false,id -> false);
        var value = color.at(0,1,1);
        same(1.0f,value.r());
        same(128.0f/255.0f,value.g());
        same(0.0f,value.b());

        String light = "minecraft:gameplay/sky_light_level";
        var weather = EnvironmentAttributes.compile(light,Map.of(),List.of(),true,id -> false);
        same(15.0f,weather.at(0,0,0).number());
        same(13.28125f,weather.at(0,0.5f,0).number());
        same(9.19921875f,weather.at(0,1,1).number());
        String bees = "minecraft:gameplay/bees_stay_in_hive";
        var flag = EnvironmentAttributes.compile(bees,Map.of(),List.of(),true,id -> false);
        assert !flag.at(0,0,0).flag();
        assert flag.at(0,0.125f,0).flag();
    }

    private static void authenticBundleIsExplicit() throws IOException {
        var fake = Files.createTempFile("calcite-environment-", ".jar");
        try {
            try {
                EnvironmentOracle.open(fake);
                throw new AssertionError("unverified bundle admitted");
            } catch (IOException expected) {
                assert expected.getMessage().contains("SHA-256");
            }
        } finally { Files.deleteIfExists(fake); }
    }

    private static void smokeBundle(Path bundle) throws IOException {
        var oracle=EnvironmentOracle.open(bundle);
        var in=ByteBuffer.allocate(16).putLong(0).putFloat(0).putFloat(0).array();
        var fields=Map.<String,Object>of("type","minecraft:the_nether","weather",false,"read",List.of(
                "minecraft:gameplay/water_evaporates","minecraft:gameplay/sky_light_level"));
        var value=ByteBuffer.wrap(oracle.run(fields,List.of(in)));
        assert value.get()==1;
        same(4.0f,value.getFloat());
        assert !value.hasRemaining();
        rejects(() -> oracle.run(fields,List.of(new byte[15])));
    }

    private static void rejects(Runnable body) {
        try { body.run(); throw new AssertionError("malformed environment input admitted"); }
        catch (IllegalArgumentException expected) { }
    }

    private static void same(float expected,float actual) {
        assert Float.floatToIntBits(expected)==Float.floatToIntBits(actual) : expected + " != " + actual;
    }
}
