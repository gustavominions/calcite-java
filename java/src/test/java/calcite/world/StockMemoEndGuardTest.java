package calcite.world;

import java.util.Map;

public final class StockMemoEndGuardTest {
    public static void main(String[] args) {
        var end=ClimateBiomeSource.read(Map.of("type","minecraft:the_end"));
        var fixed=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        String realm="minecraft:the_end",noise="minecraft:end";
        var stock=new NoiseTerrain.Level(0,256);
        require(StockWorldGeneration.compactFreshEnd(realm,realm,noise,stock,end,false),"stock End");
        require(!StockWorldGeneration.compactFreshEnd("minecraft:overworld",realm,noise,stock,end,false),"foreign dimension");
        require(!StockWorldGeneration.compactFreshEnd(realm,"example:end_like",noise,stock,end,false),"foreign dimension type");
        require(!StockWorldGeneration.compactFreshEnd(realm,realm,"minecraft:overworld",stock,end,false),"foreign preset");
        require(!StockWorldGeneration.compactFreshEnd(realm,realm,noise,stock,fixed,false),"foreign biome source");
        require(!StockWorldGeneration.compactFreshEnd(realm,realm,noise,stock,end,true),"altered light policy");
        require(!StockWorldGeneration.compactFreshEnd(realm,realm,noise,new NoiseTerrain.Level(0,128),end,false),
                "custom End height");
        require(!StockWorldGeneration.compactFreshEnd(realm,realm,noise,new NoiseTerrain.Level(-16,256),end,false),
                "custom End floor");
        require(!StockTerrainMemo.bounded(false).compactFeatures(),"standard memo remains available");
        System.out.println("Only stock End selects the compact decoration memo");
    }
    private static void require(boolean condition,String detail) {
        if(!condition)throw new AssertionError(detail);
    }
}
