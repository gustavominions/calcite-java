package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.SavedRandomSequences;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;

public final class StockLootAliasesTest {
    public static void main(String[] args)throws Exception {
        var blocks=VanillaWorldRegistries.v26_4_1();
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var supported=new HashSet<Integer>();
        int count=0,empty=0;
        for(int type=0;type<blocks.blockTypeCount();type++){
            int state=blocks.blockStates().decode(new StringTag(blocks.blockName(type)));
            if(loot.supports(state))supported.add(type);
            if(loot.tableName(state).isEmpty())empty++;
        }
        try(var input=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockLootAliasesTest.class.getResourceAsStream("/calcite/runtime/stock-loot-aliases-26.4.1.tsv")),StandardCharsets.US_ASCII))){
            for(String line;(line=input.readLine())!=null;){
                var f=line.split("\t",-1);int id=Integer.parseInt(f[0]);
                int state=blocks.blockStates().decode(new StringTag(blocks.blockName(id)));
                assert loot.tableName(state).equals(f[1].equals("-")?Optional.empty():Optional.of(f[1])):line;
                count++;
            }
        }
        assert count==85;
        var seq=SavedRandomSequences.load(42,Optional.empty());
        var live=loot.withSequences(()->seq);
        int wall=blocks.blockStates().decode(new StringTag("minecraft:wall_torch"));
        int torch=blocks.blockStates().decode(new StringTag("minecraft:torch"));
        assert live.tableName(wall).equals(live.tableName(torch));
        var drops=live.drops(wall,null,()->{throw new AssertionError("level random used");});
        assert drops.size()==1&&drops.getFirst().item()==StockItemData.id("minecraft:torch")&&drops.getFirst().count()==1;
        var names=(CompoundTag)seq.packed().children().get("sequences");
        assert names.children().containsKey("minecraft:blocks/torch")&&!names.children().containsKey("minecraft:blocks/wall_torch");
        int air=blocks.blockStates().decode(new StringTag("minecraft:air"));
        assert live.tableName(air).isEmpty();
        assert loot.withSequences(()->{throw new AssertionError("no table must not access sequences");})
                .drops(air,null,()->{throw new AssertionError("no table must not draw");}).isEmpty();
        System.out.println("85 stock aliases; "+supported.size()+"/"+blocks.blockTypeCount()+" block types admitted, "+empty+" native no-table types");
    }
}
