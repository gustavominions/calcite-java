package calcite.world;

import java.util.List;
import java.util.Map;

/** Strict stock generation-input compatibility; unrelated storage/ticket capabilities are separate. */
public final class StockFreshBatchShapeTest {
    public static void main(String[] args) {
        String world="minecraft:overworld";
        var stock=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset",world));
        var nether=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:nether"));
        var fixed=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        var written=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","biomes",List.of(Map.of(
                "biome","plains","parameters",Map.of("temperature",0,"humidity",0,"continentalness",0,
                "erosion",0,"depth",0,"weirdness",0,"offset",0)))));
        var level=new NoiseTerrain.Level(-64,384);
        check(StockWorldGeneration.freshBatchShape(world,world,world,level,stock,true,false,true),"stock Overworld refused");
        check(!StockWorldGeneration.freshBatchShape("other:world",world,world,level,stock,true,false,true),"foreign realm accepted");
        check(!StockWorldGeneration.freshBatchShape(world,"other:type",world,level,stock,true,false,true),"foreign type accepted");
        check(!StockWorldGeneration.freshBatchShape(world,world,"minecraft:large_biomes",level,stock,true,false,true),"foreign noise accepted");
        check(!StockWorldGeneration.freshBatchShape(world,world,world,new NoiseTerrain.Level(-64,128),stock,true,false,true),"custom height accepted");
        check(!StockWorldGeneration.freshBatchShape(world,world,world,new NoiseTerrain.Level(-32,384),stock,true,false,true),"custom floor accepted");
        for(var alien:List.of(nether,fixed,written))
            check(!StockWorldGeneration.freshBatchShape(world,world,world,level,alien,true,false,true),"non-stock source accepted");
        check(!StockWorldGeneration.freshBatchShape(world,world,world,level,stock,false,false,true),"wrong sky accepted");
        check(!StockWorldGeneration.freshBatchShape(world,world,world,level,stock,true,true,true),"structures accepted");
        check(!StockWorldGeneration.freshBatchShape(world,world,world,level,stock,true,false,false),"missing templates accepted");
        System.out.println("Stock fresh batch shape: exact built-in Overworld only; 11 incompatible inputs refused");
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
