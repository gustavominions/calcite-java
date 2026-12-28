package calcite;

import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.StockGeneratorChecker;
import java.util.List;

/** Native render.generate.said English text, including detached literal names. */
public final class GeneratorCheckMessageTest {
    public static void main(String[] args){
        var first=new StockGeneratorChecker.Run(1,false);
        var now=new StockGeneratorChecker.Run(4,true);
        var pos=new ChunkPos(-3,2);
        var cell=new StockGeneratorChecker.Mismatch(pos,first,now,new BlockPos(-43,-61,38),"block",
                "minecraft:dirt","{id:\"minecraft:stone\",properties:{literal:\"b\"}}",List.of());
        String expected="Chunk -3, 2 isn't the same with --workers 4 in reverse order as with --workers 1\n"
                +"The block at -43, -61, 38 was minecraft:dirt and is now {id:\"minecraft:stone\",properties:{literal:\"b\"}}";
        if(!GeneratorCheckCommand.mismatchText(cell).equals(expected))throw new AssertionError(GeneratorCheckCommand.mismatchText(cell));
        var saved=new StockGeneratorChecker.Mismatch(pos,first,now,null,"parts",null,null,List.of("sections","structures"));
        if(!GeneratorCheckCommand.mismatchText(saved).endsWith("Its blocks and biomes are the same. What isn't, by its name in the saved chunk: sections, structures"))
            throw new AssertionError(GeneratorCheckCommand.mismatchText(saved));
        System.out.println("two exact native English mismatch diagnostics");
    }
}
