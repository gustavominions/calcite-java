package calcite.world;

import calcite.runtime.StockBlockLoot;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

public final class StockFinalBlockLootTest {
    public static void main(String[] args)throws Exception {
        var blocks=VanillaWorldRegistries.v26_4_1();
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var admitted=new HashSet<Integer>();
        for(int id=0;id<blocks.blockTypeCount();id++){
            int state=blocks.blockStates().decode(new StringTag(blocks.blockName(id)));
            if(loot.supports(state))admitted.add(id);
        }
        assert admitted.size()==blocks.blockTypeCount():admitted.size();
        System.out.println("admitted stock block types: "+admitted.size()+"/"+blocks.blockTypeCount());
        var silk=new Stack(StockItemData.id("minecraft:diamond_pickaxe"),1,List.of(new Change(Component.ENCHANTMENTS,
                new StockItemEnchantments.Levels(Map.of(StockEnchantmentRegistry.builtin().index("minecraft:silk_touch"),1)))));
        int rows=0;
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockFinalBlockLootTest.class.getResourceAsStream("/calcite/world/stock-final-block-loot-26.4.1.tsv")),StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);
                String id="minecraft:"+f[0];
                int state=blocks.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(id),"properties",
                        new CompoundTag(f[1].isEmpty()?Map.of():Map.of(f[1],new StringTag(f[2]))))));
                assert loot.tableName(state).orElseThrow().equals(f[4]);
                var be=(CompoundTag)SnbtInspection.parse(f[5],true);
                var data=SavedRandomSequences.load(42,Optional.empty());
                var result=loot.withSequences(()->data).drops(state,f[3].equals("1")?silk:null,
                        ()->{throw new AssertionError("wrong RNG");},new StockBlockLoot.BlockContext(true,
                                (x,y,z)->OptionalInt.empty(),Optional.of(be)));
                assert result.size()==f.length-8:line+" => "+result;
                for(int i=0;i<result.size();i++){
                    var expected=SnbtInspection.parse(f[6+i],true);
                    var saved=StockItemData.toSavedPlay(result.get(i));
                    assert expected.equals(saved):line+" => "+saved;
                    var read=StockItemData.fromSavedPlay(saved);
                    assert read.status()==StockItemData.Read.DecodedStatus.OK:read.diagnostic();
                    assert StockItemData.hashVisiblePlay(result.get(i)).equals(StockItemData.hashVisiblePlay(read.stack()));
                }
                var records=(CompoundTag)data.packed().children().get("sequences");
                var rng=((CompoundTag)records.children().get(f[4])).children().get("source");
                assert Arrays.equals(((LongArrayTag)rng).value(),new long[]{Long.parseLong(f[f.length-2]),
                        Long.parseLong(f[f.length-1])});
                rows++;
            }
        }
        assert rows==7:rows;
        System.out.println("seven final stock table contexts, saved/visible round trips and RNG states exact");
    }
}
