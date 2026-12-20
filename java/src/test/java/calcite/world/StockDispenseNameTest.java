package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ProtocolException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockDispenseNameTest {
    public static void main(String[] args) throws Exception {
        var codec = ScalarItemStacks.builtin();
        if (codec.componentId(ScalarItemStacks.Component.DISPENSE_BEHAVIOR)!=45)
            throw new AssertionError("incorrect stock dispense behavior ID");
        for (String item : List.of("paper","shears","potato","potion")) {
            String value = "{id:" + item + ",components:{dispense_behavior:'minecraft:dropper'}}";
            var document = read(value,"nbt");
            var wire = read(value,"wire");
            if (document.unsupported()!=null || wire.unsupported()!=null) throw new AssertionError("missing named behavior");
            var decoded = ItemsStockOracle.run(Map.of("from","wire","to","nbt"),wire.data());
            if (decoded.unsupported()!=null || !Arrays.equals(document.data().getFirst(),decoded.data().getFirst()))
                throw new AssertionError("could not round trip named behavior");
            var ordinary = (NbtCodec.CompoundTag)SnbtInspection.parse(value, false);
            if (StockItemData.fromSavedPlay(ordinary).status()!=StockItemData.Read.DecodedStatus.UNSUPPORTED)
                throw new AssertionError("named behaviors unexpectedly accepted as ordinary item input");
            var stack = StockItemData.fromOracleFields(ordinary.children(),true).stack();
            try {
                codec.writeCreative((short)36,stack);
                throw new AssertionError("named behaviors unexpectedly accepted as creative input");
            } catch (ProtocolException expected) { }
        }
        var bare = read("{id:shears}","wire");
        var explicit = read("{id:shears,components:{dispense_behavior:'minecraft:shears'}}","wire");
        if (!Arrays.equals(bare.data().getFirst(),explicit.data().getFirst()))
            throw new AssertionError("vanilla stock prototype was not recognized");
        for (String unsupported : List.of("'example:custom'","[{type:'minecraft:drop_item'}]")) {
            var denied = read("{id:paper,components:{dispense_behavior:"+unsupported+"}}","wire");
            if (denied.unsupported()==null || !denied.data().isEmpty())
                throw new AssertionError("inline or custom behavior passed");
        }
    }

    private static ItemsStockOracle.Result read(String body,String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from","snbt","to",to,"value",body),List.of());
    }
}
