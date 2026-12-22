package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.world.SavedRandomSequences;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;

public final class StockBlockLootModifiersTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final RandomGenerator FORBIDDEN=()->{throw new AssertionError("wrong random stream");};
    private static long[] state(SavedRandomSequences data,String id){
        var rows=(CompoundTag)data.packed().children().get("sequences");
        return ((LongArrayTag)((CompoundTag)rows.children().get(id)).children().get("source")).value();
    }
    public static void main(String[] args)throws Exception {
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        var bundle=Path.of(System.getenv("CALCITE_TEST_SERVER_JAR"));
        var loot=StockBlockLoot.load(bundle,registry);
        var supported=new HashSet<Integer>();
        for(int id=0;id<R.blockStates().size();id++)if(loot.supports(id))supported.add(R.blockType(id));
        System.out.println("supported stock block types: "+supported.size()+"/"+R.blockTypeCount());
        if(args.length>0&&args[0].equals("--count-only"))return;
        var pick=new Stack(StockItemData.id("minecraft:diamond_pickaxe"),1,List.of(new Change(Component.ENCHANTMENTS,
                new StockItemEnchantments.Levels(Map.of(StockEnchantmentRegistry.builtin().index("minecraft:fortune"),3)))));
        SavedRandomSequences sequences=null;
        StockBlockLoot live=null;
        int rows=0;
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockBlockLootModifiersTest.class.getResourceAsStream("/calcite/runtime/stock-block-loot-modifiers-26.4.1.tsv")),
                StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                String[] fields=line.split("\t",-1);
                var id="minecraft:"+fields[0];String sequence="minecraft:blocks/"+fields[0];
                int block=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(id),"properties",new CompoundTag(
                        fields[1].isEmpty()?Map.of():Map.of(fields[1],new StringTag(fields[2]))))));
                if(fields[4].equals("0")){
                    sequences=SavedRandomSequences.load(42,Optional.empty());
                    var owned=sequences;
                    live=loot.withSequences(()->owned);
                }
                var stacks=live.drops(block,fields[3].equals("1")?pick:null,FORBIDDEN);
                assert stacks.size()==fields.length-7:line+" => "+stacks;
                for(int i=0;i<stacks.size();i++){
                    String[] expected=fields[i+5].split("=");
                    var actual=stacks.get(i);
                    assert actual.item()==StockItemData.id(expected[0])&&actual.count()==Integer.parseInt(expected[1]):
                            line+" => "+stacks;
                }
                assert Arrays.equals(state(sequences,sequence),new long[]{Long.parseLong(fields[fields.length-2]),
                        Long.parseLong(fields[fields.length-1])}):line;
                rows++;
            }
        }
        assert rows==112:rows;
        System.out.println("stock loot: 112 native table rolls and two-word RNG states");
    }
}
