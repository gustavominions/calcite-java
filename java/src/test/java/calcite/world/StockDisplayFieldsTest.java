package calcite.world;

import calcite.data.JsonReader;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockDisplayFieldsTest {
    public static void main(String[] args) throws Exception {
        for (String target : List.of("nbt", "wire", "hash")) {
            var ints = read("{id:paper,components:{profile:{id:[I;-1,2,3,4]}}}", target);
            for (String tag : List.of("[B;-1b,2b,3b,4b]", "[L;-1L,2L,3L,4L]")) {
                var converted = read("{id:paper,components:{profile:{id:" + tag + "}}}", target);
                if (!ints.output().equals(converted.output()) || converted.unsupported()!=null ||
                        !Arrays.deepEquals(ints.data().toArray(), converted.data().toArray()))
                    throw new AssertionError("different display field for " + tag + " -> " + target);
            }
        }
        String doc="{id:paper,components:{profile:{id:[I;1,2,3]}}}";
        var bad=read(doc,"nbt");
        if (!bad.output().equals(Map.of("error","Failed to parse either. First: Input is not a list of 4 ints; "
                +"No key name in MapLike[{id:[I;1,2,3]}]; Input is not a list of 4 ints; Second: Not a string"
                +" missed input: {profile:{id:[I;1,2,3]}}","partial",true)) || !bad.data().isEmpty())
            throw new AssertionError("wrong partial record diagnostic: " + bad);
        var partial = read("{id:paper,components:{profile:{name:'A',id:[I;1,2,3,4,5]}}}", "wire");
        String message = (String)partial.output().get("error");
        if (message == null || !message.startsWith("Input is not a list of 4 ints; Input is not a list of 4 ints missed input: "))
            throw new AssertionError("native kept the partial display record: " + partial);
        var ordinary = JsonReader.parseDocument("{\"id\":\"paper\",\"components\":{\"profile\":\"two words\"}}");
        if (StockItemData.fromDataPack((Map<?,?>)ordinary).status() != StockItemData.Read.DecodedStatus.UNSUPPORTED)
            throw new AssertionError("detached diagnostics changed the ordinary stock projection");
        var unknown = read("{id:paper,components:{profile:{id:[I;1,2],texture:'w:skin'}}}", "wire");
        if (unknown.unsupported() == null || !unknown.data().isEmpty()) throw new AssertionError("mixed profile");
    }
    private static ItemsStockOracle.Result read(String doc,String target) throws Exception {
        return ItemsStockOracle.run(Map.of("from","snbt","to",target,"value",doc), List.of());
    }
}
