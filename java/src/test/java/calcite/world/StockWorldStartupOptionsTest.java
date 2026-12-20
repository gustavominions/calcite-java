package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;

/** Startup options and saved settings without generating terrain or opening a listener. */
public final class StockWorldStartupOptionsTest {
    private StockWorldStartupOptionsTest() {}

    public static void main(String[] args) throws Exception {
        var parse=method(Class.forName("calcite.OnlineServer"),"options",String[].class);
        var normal=parse.invoke(null,(Object)new String[]{"--world","world","--assets","assets","--create-seed","-42","--bonus-chest"});
        check((Boolean)field(normal,"bonusChest"),"normal creation enables bonus chest");
        check(Long.valueOf(-42).equals(field(normal,"createSeed")),"normal seed preserved");
        var flat=parse.invoke(null,(Object)new String[]{"--world","world","--assets","assets","--create-flat-seed","7"});
        check(!(Boolean)field(flat,"bonusChest"),"bonus chest defaults off");
        check(Long.valueOf(7).equals(field(flat,"createFlatSeed")),"flat seed preserved");
        rejected(parse,"--world","world","--assets","assets","--bonus-chest");
        rejected(parse,"--world","world","--assets","assets","--create-seed","1","--create-flat-seed","2");
        rejected(parse,"--world","world","--assets","assets","--create-seed","1","--bonus-chest","--bonus-chest");

        var settings=method(StockWorldInitializer.class,"settings",long.class,boolean.class,boolean.class);
        for(boolean isFlat:new boolean[]{false,true})for(boolean bonus:new boolean[]{false,true}){
            var data=(CompoundTag)settings.invoke(null,-42L,isFlat,bonus);
            check(data.children().get("seed").equals(new LongTag(-42)),"saved seed");
            check(data.children().get("bonus_chest").equals(new ByteTag((byte)(bonus?1:0))),"saved bonus flag");
            var dimensions=(CompoundTag)data.children().get("dimensions");
            var overworld=(CompoundTag)dimensions.children().get("minecraft:overworld");
            var generator=(CompoundTag)overworld.children().get("generator");
            check(generator.children().get("type").equals(new StringTag(isFlat?"minecraft:flat":"minecraft:noise")),
                    "saved generator type");
            var nether=(CompoundTag)dimensions.children().get("minecraft:the_nether");
            var netherGenerator=(CompoundTag)nether.children().get("generator");
            var netherSource=(CompoundTag)netherGenerator.children().get("biome_source");
            check(nether.children().get("type").equals(new StringTag("minecraft:the_nether")),"saved nether dimension type");
            check(netherGenerator.children().get("settings").equals(new StringTag("minecraft:nether")),"saved nether noise settings");
            check(netherSource.children().get("preset").equals(new StringTag("minecraft:nether")),"saved nether biome preset");
            ClimateBiomeSource.read(java.util.Map.of("type",((StringTag)netherSource.children().get("type")).value(),
                    "preset",((StringTag)netherSource.children().get("preset")).value()));
        }
        StockWorldInitializer.class.getMethod("createFlat",Path.class,Path.class,long.class,boolean.class);
        StockWorldInitializer.class.getMethod("createNormal",Path.class,Path.class,long.class,boolean.class);
        System.out.println("Stock startup options and saved settings verified");
    }

    private static Method method(Class<?> type,String name,Class<?>... parameters)throws Exception {
        var method=type.getDeclaredMethod(name,parameters);
        method.setAccessible(true);
        return method;
    }
    private static Object field(Object object,String name)throws Exception {
        return method(object.getClass(),name).invoke(object);
    }
    private static void rejected(Method parse,String... args)throws Exception {
        try {
            parse.invoke(null,(Object)args);
            throw new AssertionError("invalid startup options accepted");
        }catch(InvocationTargetException expected){
            check(expected.getCause() instanceof IllegalArgumentException,"expected option validation failure");
        }
    }
    private static void check(boolean value,String message){
        if(!value)throw new AssertionError(message);
    }
}
