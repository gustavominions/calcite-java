package calcite.world;

import calcite.runtime.StockBlockLoot;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.HashSet;

public final class StockBlockLootComponentsTest {
    public static void main(String[] args)throws Exception {
        var blocks=VanillaWorldRegistries.v26_4_1();
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var admitted=new HashSet<Integer>();
        for(int type=0;type<blocks.blockTypeCount();type++){
            int state=blocks.blockStates().decode(new StringTag(blocks.blockName(type)));
            if(loot.supports(state))admitted.add(type);
        }
        System.out.println("admitted stock types: "+admitted.size()+"/"+blocks.blockTypeCount());
        if(args.length>0&&args[0].equals("--count-only"))return;
        int rows=0,refused=0;
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                StockBlockLootComponentsTest.class.getResourceAsStream("/calcite/world/stock-block-loot-components-26.4.1.tsv")),StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                String[] f=line.split("\t",-1);
                var id="minecraft:"+f[0];
                var state=blocks.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(id),"properties",new CompoundTag(
                        f[1].isEmpty()?Map.of():Map.of(f[1],new StringTag(f[2]))))));
                var be=(CompoundTag)SnbtInspection.parse(f[3],true);
                var expected=(CompoundTag)SnbtInspection.parse(f[4],true);
                var data=SavedRandomSequences.load(42,Optional.empty());
                var live=loot.withSequences(()->data);
                java.util.List<calcite.wire.ScalarItemStacks.Stack> result;
                try {
                    result=live.drops(state,null,()->{throw new AssertionError("wrong random source");},new StockBlockLoot.BlockContext(
                            true,(x,y,z)->OptionalInt.empty(),Optional.of(be)));
                } catch(StockBlockLoot.UnsupportedLoot unsupported) {
                    // The block state component isn't admitted by the live stock projection yet.
                    assert f[0].endsWith("copper_golem_statue")&&unsupported.getMessage().contains("copy_state"):line;
                    refused++;continue;
                }
                assert result.size()==1:line;
                var saved=StockItemData.toSavedPlay(result.getFirst());
                assert expected.equals(saved):line+" vs "+saved;
                var entries=(CompoundTag)data.packed().children().get("sequences");
                var packed=((CompoundTag)entries.children().get("minecraft:blocks/"+f[0])).children().get("source");
                assert Arrays.equals(((LongArrayTag)packed).value(),new long[]{Long.parseLong(f[5]),Long.parseLong(f[6])});
                rows++;
            }
        }
        assert rows==4&&refused==2:rows+"/"+refused;
        var interactive=new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),"components",new CompoundTag(Map.of(
                "minecraft:custom_name",new CompoundTag(Map.of("text",new StringTag("click"),
                        "click_event",new CompoundTag(Map.of("action",new StringTag("run_command"),"command",new StringTag("/say test")))))))));
        assert StockItemData.fromSavedPlay(interactive).status()==StockItemData.Read.DecodedStatus.UNSUPPORTED;
        System.out.println("four stock component loot outputs + RNG states exact; interactive names and block state projection refused");
    }
}
