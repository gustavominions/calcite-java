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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.random.RandomGenerator;

public final class StockBlockLootContextTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final RandomGenerator FORBIDDEN=()->{throw new AssertionError("wrong random stream");};
    private static long[] state(SavedRandomSequences data,String id){
        var rows=(CompoundTag)data.packed().children().get("sequences");
        return ((LongArrayTag)((CompoundTag)rows.children().get(id)).children().get("source")).value();
    }
    private static int block(String id,String property,String value){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(id),"properties",
                new CompoundTag(Map.of(property,new StringTag(value))))));
    }
    public static void main(String[] args)throws Exception {
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var silk=new Stack(StockItemData.id("minecraft:diamond_shovel"),1,List.of(new Change(Component.ENCHANTMENTS,
                new StockItemEnchantments.Levels(Map.of(StockEnchantmentRegistry.builtin().index("minecraft:silk_touch"),1)))));
        var shears=new Stack(StockItemData.id("minecraft:shears"),1,List.of());
        SavedRandomSequences sequences=null;
        StockBlockLoot live=null;
        int rows=0;
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockBlockLootContextTest.class.getResourceAsStream("/calcite/runtime/stock-block-loot-context-26.4.1.tsv")),
                StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);
                String id="minecraft:"+f[0],name="minecraft:blocks/"+f[0];
                int current=block(id,f[1],f[2]);
                boolean paired=f[4].equals("1"),plant=f[0].equals("tall_grass")||f[0].equals("large_fern");
                int dy=f[2].equals("upper")?-1:1;
                var context=new StockBlockLoot.BlockContext(f[3].equals("1"),(x,y,z)->
                        paired&&plant&&x==0&&y==dy&&z==0?OptionalInt.of(block(id,"half",dy==1?"upper":"lower")):OptionalInt.empty());
                if(f[6].equals("0")){
                    sequences=SavedRandomSequences.load(42,Optional.empty());
                    var owned=sequences;live=loot.withSequences(()->owned);
                }
                var got=live.drops(current,f[5].equals("1")?(plant?shears:silk):null,FORBIDDEN,context);
                assert got.size()==f.length-9:line+" => "+got;
                for(int i=0;i<got.size();i++){
                    var exp=f[7+i].split("=");
                    assert got.get(i).item()==StockItemData.id(exp[0])&&got.get(i).count()==Integer.parseInt(exp[1]):line+" => "+got;
                }
                assert Arrays.equals(state(sequences,name),new long[]{Long.parseLong(f[f.length-2]),Long.parseLong(f[f.length-1])}):line;
                rows++;
            }
        }
        assert rows==384:rows;
        System.out.println("stock loot context: "+rows+" actual native rolls and RNG states");
    }
}
