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
import calcite.wire.ScalarItemStacks.ItemModel;
import calcite.wire.ScalarItemStacks.ItemName;
import calcite.wire.ScalarItemStacks.ItemRarity;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class StockPresentationTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();

    private record Sample(String from,String text,List<byte[]> blobs) {
        Sample(String from,String text) { this(from,text,List.of()); }
        ItemsStockOracle.Result to(String format) throws Exception {
            return ItemsStockOracle.run(Map.of("from",from,"value",text,"to",format),blobs);
        }
    }

    public static void main(String[] args) throws Exception {
        var inputs = Map.of(
                "same",stack("paper","{\"rarity\":\"common\",\"item_model\":\"paper\",\"item_name\":{\"translate\":\"item.minecraft.paper\"},\"break_sound\":\"entity.item.break\"}"),
                "other",stack("paper","{\"item_model\":\"stone\",\"item_name\":{\"translate\":\"block.minecraft.paper\"},\"rarity\":\"rare\",\"repair_cost\":1}"),
                "block",stack("stone","{\"item_name\":{\"translate\":\"block.minecraft.stone\"},\"custom_name\":\"S\"}"),
                "literal",stack("paper","{\"item_name\":\"Example name\",\"break_sound\":\"minecraft:block.stone.break\"}"),
                "removed",stack("paper","{\"!item_name\":{},\"!item_model\":{},\"!rarity\":{},\"!break_sound\":{}}"),
                "rarity",stack("paper","{\"rarity\":\"epic\"}"),
                "saved-order",new Sample("snbt","""
                        {id:paper,components:{item_name:{translate:"block.minecraft.paper"},
                          item_model:"minecraft:stone",rarity:rare,repair_cost:1}}
                        """));
        int count = 0;
        try(var fixture = StockPresentationTest.class.getResourceAsStream("stock-presentation-native-26.4.1.tsv")) {
            if(fixture == null) throw new AssertionError("missing original stock presentation capture");
            for(String row : new String(fixture.readAllBytes(),StandardCharsets.UTF_8).lines().toList()) {
                var f = row.split("\t",5);
                equal("V",f[0],row);
                var sample = Objects.requireNonNull(inputs.get(f[1]));
                var wire = new Sample("wire","",List.of(HEX.parseHex(f[2])));
                for(var source : List.of(sample,wire)) {
                    payload(f[2],source.to("wire"),row);
                    payload(f[3],source.to("nbt"),row);
                    var expected = (Map<?,?>)JsonReader.parseDocument(f[4]);
                    var hash = (Map<?,?>)expected.get("hash");
                    var added = new TreeMap<String,Integer>();
                    ((Map<?,?>)hash.get("added")).forEach((k,v)->added.put((String)k,number(v)));
                    var want = Map.of("empty",false,"hash",Map.of("count",number(hash.get("count")),
                            "item",hash.get("item"),"added",added,"removed",hash.get("removed")));
                    var actual = source.to("hash");
                    equal(null,actual.unsupported(),row);
                    equal(want,actual.output(),row);
                    equal(List.of(),actual.data(),row);
                }
                var bytes = new PacketReader(HEX.parseHex(f[3]));
                var tag = (CompoundTag)NbtCodec.readNetwork(bytes,NbtCodec.DEFAULT_LIMITS);
                bytes.finish();
                var restored = StockItemData.fromSaved(tag,true);
                equal(StockItemData.Read.DecodedStatus.OK,restored.status(),row);
                // saved compounds keep their own key order, not the original document's patch order
                equal(f[3],HEX.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(restored.stack(),true))),row);
                var original = StockItemData.fromClientboundStack(new PacketReader(HEX.parseHex(f[2])),true);
                equal(StockItemData.hashVisible(original,true),StockItemData.hashVisible(restored.stack(),true),row);
                count++;
            }
        }
        equal(inputs.size(),count,"native captures");
        equal(9,ITEMS.componentId(Component.ITEM_NAME),"item name ID");
        equal(10,ITEMS.componentId(Component.ITEM_MODEL),"item model ID");
        equal(12,ITEMS.componentId(Component.RARITY),"rarity ID");
        equal(84,ITEMS.componentId(Component.BREAK_SOUND),"break sound ID");
        int paper = StockItemData.id("minecraft:paper");
        var defaults = ITEMS.item(paper).defaults();
        equal(new ItemName("item.minecraft.paper",true),defaults.get(Component.ITEM_NAME),"paper title");
        equal(new ItemModel("minecraft:paper"),defaults.get(Component.ITEM_MODEL),"paper model");
        equal(ItemRarity.COMMON,defaults.get(Component.RARITY),"paper rarity");
        int soundId = ITEMS.stockBreakSoundId("minecraft:entity.item.break");
        equal("minecraft:entity.item.break",ITEMS.stockBreakSoundName(soundId),"sound registry round trip");
        for(int i=0;i<ITEMS.itemCount();i++) {
            var item = ITEMS.item(i).defaults();
            if(!item.containsKey(Component.ITEM_NAME)||!item.containsKey(Component.ITEM_MODEL)
                    ||!item.containsKey(Component.RARITY)||!item.containsKey(Component.BREAK_SOUND))
                throw new AssertionError("missing pinned item presentation at "+i);
        }

        String bad = "{\"rarity\":\"legendary\"}";
        var invalid = stack("paper",bad).to("wire");
        equal(null,invalid.unsupported(),"rarity is a pinned diagnostic");
        equal(Map.of("error","Unknown element name: legendary missed input: " + bad,
                "partial",true),invalid.output(),"unknown rarity text");
        for(String outside : List.of("{\"item_name\":{\"text\":\"t\",\"bold\":true}}", "{\"item_model\":\"Not a resource id\"}", "{\"break_sound\":{\"sound_id\":\"entity.item.break\"}}", "{\"break_sound\":\"minecraft:unknown\"}")) {
            if(stack("paper",outside).to("wire").unsupported() == null)
                throw new AssertionError("presentation outside the stock subset was accepted");
        }
        var nbt = (CompoundTag)SnbtInspection.parse("{id:paper,components:{item_name:Example}}",false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSaved(nbt).status(),"ordinary saved codec is unchanged");
        var stack = StockItemData.fromSaved(nbt,true).stack();
        rejects(()->StockItemData.toSaved(stack));
        rejects(()->ITEMS.stockBookCodec().write(new PacketWriter(),stack));
        rejects(()->ITEMS.writeCreative((short)0,stack));
        System.out.println("Stock presentation: seven exact wire/NBT/hash captures, including default elision and named sounds.");
    }

    private static Sample stack(String id,String components) {
        return new Sample("json","{\"id\":\""+id+"\",\"components\":"+components+"}");
    }

    private static int number(Object value) { return Integer.parseInt(((NumberToken)value).text()); }

    private static void payload(String want,ItemsStockOracle.Result got,String row) {
        equal(null,got.unsupported(),row);
        equal(Map.of("empty",false),got.output(),row);
        equal(1,got.data().size(),row);
        equal(want,HEX.formatHex(got.data().getFirst()),row);
    }

    @FunctionalInterface private interface Action { void run() throws Exception; }
    private static void rejects(Action action) throws Exception {
        try { action.run(); throw new AssertionError("presentation accepted by an earlier codec"); }
        catch(ProtocolException expected) {}
    }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
