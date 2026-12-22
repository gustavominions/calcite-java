package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.world.SavedRandomSequences;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;

public final class StockNamedLootSequenceTest {
    private static final RandomGenerator FORBIDDEN=()->{throw new AssertionError("wrong random stream");};
    private static long[] state(SavedRandomSequences data,String id){
        var rows=(CompoundTag)data.packed().children().get("sequences");
        return ((LongArrayTag)((CompoundTag)rows.children().get(id)).children().get("source")).value();
    }
    private static int state(String id){
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(id));
    }
    private static int item(String id){return StockItemData.id("minecraft:"+id);}
    public static void main(String[] args)throws Exception {
        var registry=Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"));
        var bundle=Path.of(System.getenv("CALCITE_TEST_SERVER_JAR"));
        var loot=StockBlockLoot.load(bundle,PinnedVanillaRegistrySnapshot.load(registry));
        var data=SavedRandomSequences.load(42,Optional.empty());
        var live=loot.withSequences(()->data);
        data.checkpointed();
        var stone=live.drops(state("minecraft:stone"),new ScalarItemStacks.Stack(item("iron_pickaxe"),1,List.of()),FORBIDDEN);
        assert stone.size()==1&&stone.getFirst().item()==item("cobblestone");
        assert !data.dirty():"single positive entry must not draw";
        var gifts=new String[]{"rabbit_hide","rabbit_foot","chicken","feather","rotten_flesh","string","phantom_membrane"};
        try(var input=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockNamedLootSequenceTest.class.getResourceAsStream("/calcite/runtime/named-loot-sequence-26.4.1.tsv")),StandardCharsets.US_ASCII))) {
            String line;int rows=0;
            while((line=input.readLine())!=null){
                var f=line.split("\t");String name=f[0];assert f.length==19;
                for(int i=1;i<=16;i++){
                    int draw=Integer.parseInt(f[i]);
                    var result=rows==0?live.namedDrops(name,null,FORBIDDEN):live.drops(state("minecraft:gravel"),null,FORBIDDEN);
                    int expected=rows==0?item(gifts[draw/10]):item(draw==1?"flint":"gravel");
                    assert result.size()==1&&result.getFirst().item()==expected:line+" at "+i;
                }
                assert Arrays.equals(state(data,name),new long[]{Long.parseLong(f[17]),Long.parseLong(f[18])});
                rows++;
            }
            assert rows==2;
        }
        assert data.dirty();
        var reopened=SavedRandomSequences.load(42,Optional.of(data.packed()));
        var other=loot.withSequences(()->reopened);
        String name="minecraft:gameplay/cat_morning_gift";
        assert live.namedDrops(name,null,FORBIDDEN).equals(other.namedDrops(name,null,FORBIDDEN));
        assert data.draw(name,1000)==reopened.draw(name,1000);
        reopened.checkpointed();
        var escaped=data.withSequence(name,random->random);
        try{escaped.nextInt();throw new AssertionError("escaped random lease");}
        catch(IllegalStateException expected){}
        // Even if a live roll throws after drawing, the state must be returned.
        try{reopened.withSequence(name,random->{random.nextFloat();throw new IllegalArgumentException("test");});}
        catch(IllegalArgumentException expected){}
        assert reopened.dirty();
        System.out.println("named loot: 32 native draws, single-entry no draw, state continuation and scoped ownership");
    }
}
