package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.List;
import java.util.Map;

public final class HistoricalChunkBudgetTest {
    public static void main(String[] args) {
        var first = new CompoundTag(Map.of("Y",new ByteTag((byte)0),
                "Blocks",new ByteArrayTag(new byte[4096])));
        var root = new CompoundTag(Map.of("Level",new CompoundTag(Map.of(
                "Sections",new ListTag(10,List.of(first))))));
        HistoricalChunkBudget.before(root,1000,1125);
        HistoricalChunkBudget.beforeHeight(root);
        var furnace = new CompoundTag(Map.of(
                "RecipesUsedSize",new IntTag(20),
                "RecipeLocation2",new StringTag("minecraft:iron_ingot"),
                "RecipeAmount2",new IntTag(3),
                "RecipeLocation9",new StringTag("minecraft:iron_ingot"),
                "RecipeAmount9",new IntTag(7),
                "RecipeLocation10",new StringTag("minecraft:gold_ingot"),
                "RecipeAmount10",new IntTag(2),
                "RecipeLocation011",new StringTag("unchanged")));
        var fixed = HistoricalVillageEraFix.block(furnace,"minecraft:furnace",2500,2501);
        var expected = new CompoundTag(Map.of(
                "minecraft:iron_ingot",new IntTag(7),
                "minecraft:gold_ingot",new IntTag(2)));
        if (!expected.equals(fixed.children().get("RecipesUsed")))
            throw new AssertionError("sparse recipes did not retain native order");
        if (!furnace.children().get("RecipeLocation011").equals(fixed.children().get("RecipeLocation011")))
            throw new AssertionError("noncanonical metadata changed");
        System.out.println("historical save budgets and ordered sparse furnace migration passed");
    }
}
