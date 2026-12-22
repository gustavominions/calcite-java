package calcite.world;

import calcite.runtime.StockBlockLoot;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

public final class StockShulkerLootTest {
    public static void main(String[] args)throws Exception {
        var blocks=VanillaWorldRegistries.v26_4_1();
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var admitted=new HashSet<Integer>();
        for(int type=0;type<blocks.blockTypeCount();type++)
            if(loot.supports(blocks.blockStates().decode(new StringTag(blocks.blockName(type)))))admitted.add(type);
        System.out.println("admitted stock types: "+admitted.size()+"/"+blocks.blockTypeCount());
        if(args.length>0&&args[0].equals("--count-only"))return;
        int rows=0;
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockShulkerLootTest.class.getResourceAsStream("/calcite/world/stock-shulker-loot-26.4.1.tsv")),StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                var f=line.split("\t",-1);
                int state=blocks.blockStates().decode(new StringTag("minecraft:"+f[0]));
                assert loot.tableName(state).orElseThrow().equals(f[1]);
                var be=(CompoundTag)SnbtInspection.parse(f[2],true);
                var expected=(CompoundTag)SnbtInspection.parse(f[3],true);
                var data=SavedRandomSequences.load(42,Optional.empty());
                var result=loot.withSequences(()->data).drops(state,null,()->{throw new AssertionError("wrong random source");},
                        new StockBlockLoot.BlockContext(true,(x,y,z)->OptionalInt.empty(),Optional.of(be)));
                assert result.size()==1:line;
                var saved=StockItemData.toSavedPlay(result.getFirst());
                assert expected.equals(saved):line+" => "+saved;
                var read=StockItemData.fromSavedPlay(saved);
                assert read.status()==StockItemData.Read.DecodedStatus.OK:read.diagnostic();
                assert StockItemData.hashVisiblePlay(result.getFirst()).equals(StockItemData.hashVisiblePlay(read.stack()));
                var entries=(CompoundTag)data.packed().children().get("sequences");
                var packed=((CompoundTag)entries.children().get(f[1])).children().get("source");
                assert Arrays.equals(((LongArrayTag)packed).value(),new long[]{Long.parseLong(f[4]),Long.parseLong(f[5])});
                rows++;
            }
        }
        assert rows==4:rows;
        var foreign=new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"components",new CompoundTag(Map.of(
                "minecraft:container_loot",new CompoundTag(Map.of("loot_table",new StringTag("minecraft:chests/simple_dungeon")))))));
        assert StockItemData.fromSavedPlay(foreign).status()==StockItemData.Read.DecodedStatus.UNSUPPORTED;
        System.out.println("four stock shulker rolls, exact saved fields and RNG; foreign loot reference refused");
    }
}
