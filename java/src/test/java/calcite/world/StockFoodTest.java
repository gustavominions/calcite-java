package calcite.world;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.FoodValue;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class StockFoodTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private record Sample(String from,String value) {}

    public static void main(String[] args) throws Exception {
        var samples = Map.of(
                "same",json("apple","{\"nutrition\":4,\"saturation\":2.4,\"can_always_eat\":false}"),
                "other",json("apple","{\"nutrition\":5,\"saturation\":2.4}"),
                "added",json("paper","{\"nutrition\":0,\"saturation\":-0.25,\"can_always_eat\":true}"),
                "remove",new Sample("snbt","{id:\"minecraft:apple\",components:{\"!minecraft:food\":{}}}"),
                "nbt-boolean",new Sample("snbt","{id:\"minecraft:paper\",components:{food:{nutrition:8,saturation:0.125d,can_always_eat:0.5f}}}"));
        int count = 0;
        try(var vectors = StockFoodTest.class.getResourceAsStream("stock-food-native-26.4.1.tsv")) {
            if(vectors == null) throw new AssertionError("missing original food vectors");
            for(String row : new String(vectors.readAllBytes(),StandardCharsets.UTF_8).lines().toList()) {
                String[] f = row.split("\t",5);
                equal("V",f[0],row);
                Sample sample = Objects.requireNonNull(samples.get(f[1]));
                var wire = HEX.parseHex(f[2]);
                expectData(f[2],probe(sample,"wire"),row);
                expectData(f[3],probe(sample,"nbt"),row);
                expectHash(f[4],probe(sample,"hash"),row);

                expectData(f[2],wire(wire,"wire"),row);
                expectData(f[3],wire(wire,"nbt"),row);
                expectHash(f[4],wire(wire,"hash"),row);
                var nbt = new PacketReader(HEX.parseHex(f[3]));
                var tag = (CompoundTag) NbtCodec.readNetwork(nbt,NbtCodec.DEFAULT_LIMITS);
                nbt.finish();
                var restored = StockItemData.fromSaved(tag,true);
                equal(StockItemData.Read.DecodedStatus.OK,restored.status(),row);
                equal(f[2],HEX.formatHex(StockItemData.toClientboundStack(restored.stack(),true)),row);
                count++;
            }
        }
        equal(samples.size(),count,"fixture size");
        equal(23,ITEMS.componentId(Component.FOOD),"food network ID");
        int defaults = 0;
        for(int i=0;i<ITEMS.itemCount();i++) if(ITEMS.item(i).defaults().containsKey(Component.FOOD)) defaults++;
        equal(44,defaults,"stock defaults");
        equal(new FoodValue(4,2.4F,false),ITEMS.item(StockItemData.id("minecraft:apple")).defaults().get(Component.FOOD),"apple");
        equal(null,ITEMS.item(StockItemData.id("minecraft:paper")).defaults().get(Component.FOOD),"paper");

        for(String malformed : List.of("{}", "{\"nutrition\":-1,\"saturation\":2.4}",
                "{\"nutrition\":1,\"saturation\":1e200}", "{\"nutrition\":1,\"saturation\":1,\"can_always_eat\":1}")) {
            if(probe(json("paper",malformed),"wire").unsupported() == null) throw new AssertionError("unsupported food "+malformed);
        }
        var food = (CompoundTag) SnbtInspection.parse("{id:\"minecraft:apple\",components:{food:{nutrition:5,saturation:2.4f}}}",false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSaved(food).status(),"ordinary saved allowlist");
        var foodStack = StockItemData.fromSaved(food,true).stack();
        expectRejection(()->StockItemData.toSaved(foodStack));
        expectRejection(()->ITEMS.slotCodec().write(new PacketWriter(),foodStack));
        expectRejection(()->ITEMS.extendedClientboundCodec().write(new PacketWriter(),foodStack));
        expectRejection(()->ITEMS.stockLiteralCodec().write(new PacketWriter(),foodStack));
        expectRejection(()->ITEMS.writeCreative((short)0,foodStack));
        System.out.println("Stock food: 44 pinned defaults, five exact native item wire/NBT/hash round trips; old codecs still reject the component.");
    }

    private static Sample json(String item,String food) {
        return new Sample("json","{\"id\":\"minecraft:"+item+"\",\"components\":{\"food\":"+food+"}}");
    }

    private static ItemsStockOracle.Result probe(Sample in,String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from",in.from(),"value",in.value(),"to",to),List.of());
    }

    private static ItemsStockOracle.Result wire(byte[] in,String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from","wire","to",to),List.of(in));
    }

    private static void expectData(String want,ItemsStockOracle.Result got,String row) {
        equal(null,got.unsupported(),row);
        equal(Map.of("empty",false),got.output(),row);
        equal(1,got.data().size(),row);
        equal(want,HEX.formatHex(got.data().getFirst()),row);
    }

    private static void expectHash(String want,ItemsStockOracle.Result got,String row) {
        var root = (Map<?,?>) JsonReader.parseDocument(want);
        var hash = (Map<?,?>) root.get("hash");
        var added = new TreeMap<String,Integer>();
        ((Map<?,?>)hash.get("added")).forEach((k,v)->added.put((String)k,parseInt(v)));
        var expected = Map.of("empty",false,"hash",Map.of("item",hash.get("item"),
                "count",parseInt(hash.get("count")),"added",added,"removed",hash.get("removed")));
        equal(null,got.unsupported(),row);
        equal(expected,got.output(),row);
        equal(List.of(),got.data(),row);
    }

    private static int parseInt(Object value) { return Integer.parseInt(((NumberToken)value).text()); }

    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }
    private static void expectRejection(CheckedAction action) throws Exception {
        try { action.run(); throw new AssertionError("food unexpectedly accepted by an earlier projection"); }
        catch(ProtocolException expected) {}
    }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
