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
import calcite.wire.ScalarItemStacks.HiveOccupants;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class StockHiveTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final String BEE = "{\"entity_data\":{\"id\":\"bee\"},\"ticks_in_hive\":0,\"min_ticks_in_hive\":0}";
    private static final String NEST = "{\"id\":\"bee_nest\",\"components\":{\"bees\":["+BEE+"]}}";

    private record Sample(String from,String text,List<byte[]> blobs) {
        Sample(String from,String text) { this(from,text,List.of()); }
        ItemsStockOracle.Result to(String format) throws Exception {
            return ItemsStockOracle.run(Map.of("from",from,"value",text,"to",format),blobs);
        }
    }

    public static void main(String[] args) throws Exception {
        var inputs = Map.of(
                "empty-default",stack("beehive","{\"bees\":[]}"),
                "remove-default",stack("bee_nest","{\"!minecraft:bees\":{}}"),
                "two-bees",stack("beehive","""
                        {"bees":[{"entity_data":{"id":"bee"},"ticks_in_hive":7,"min_ticks_in_hive":200},
                          {"entity_data":{"id":"minecraft:bee"},"ticks_in_hive":-15,"min_ticks_in_hive":600}]}
                        """),
                "bundle",stack("bundle","{\"bundle_contents\":["+NEST+"]}"),
                "bundle-extra",stack("bundle","{\"bundle_contents\":["+NEST+",{\"id\":\"feather\"}]}"),
                "empty-override",stack("paper","{\"bees\":[]}"));
        int count = 0;
        try(var fixture = StockHiveTest.class.getResourceAsStream("stock-hive-native-26.4.1.tsv")) {
            if(fixture == null) throw new AssertionError("missing original hive capture");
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
                }
                var bytes = new PacketReader(HEX.parseHex(f[3]));
                var tag = (CompoundTag)NbtCodec.readNetwork(bytes,NbtCodec.DEFAULT_LIMITS);
                bytes.finish();
                var restored = StockItemData.fromSaved(tag,true);
                equal(StockItemData.Read.DecodedStatus.OK,restored.status(),row);
                equal(f[2],HEX.formatHex(StockItemData.toClientboundStack(restored.stack(),true)),row);
                count++;
            }
        }
        equal(inputs.size(),count,"native captures");
        equal(80,ITEMS.componentId(Component.BEES),"bees component id");
        for(String hive : List.of("minecraft:beehive","minecraft:bee_nest")) {
            equal(HiveOccupants.EMPTY,ITEMS.item(StockItemData.id(hive)).defaults().get(Component.BEES),"empty hive default");
        }
        equal(null,ITEMS.item(StockItemData.id("minecraft:paper")).defaults().get(Component.BEES),"paper default");

        for(String raw : List.of(BEE.replace("\"bee\"","\"cow\""),BEE.replace("\"bee\"","\"bee\",\"Health\":8"),
                "{\"entity_data\":{\"id\":\"bee\"},\"ticks_in_hive\":3}")) {
            if(stack("beehive","{\"bees\":["+raw+"]}").to("wire").unsupported() == null)
                throw new AssertionError("hive data outside stock subset was accepted");
        }
        var full = stack("beehive","{\"bees\":["+String.join(",",java.util.Collections.nCopies(4,BEE))+"]}");
        if(full.to("wire").unsupported() == null) throw new AssertionError("hive occupant count bound");

        var hive = (CompoundTag)SnbtInspection.parse("""
                {id:"beehive",components:{bees:[{entity_data:{id:"bee"},ticks_in_hive:0,min_ticks_in_hive:0}]}}
                """,false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSaved(hive).status(),"ordinary save projection");
        var stack = StockItemData.fromSaved(hive,true).stack();
        rejects(()->StockItemData.toSaved(stack));
        rejects(()->ITEMS.stockBundleCodec().write(new PacketWriter(),stack));
        rejects(()->ITEMS.stockLabelCodec().write(new PacketWriter(),stack));
        rejects(()->ITEMS.writeCreative((short)0,stack));
        System.out.println("Stock hives: six exact native saved/wire/hash captures, including nested bundles and empty prototypes.");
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
        try { action.run(); throw new AssertionError("hives accepted by an earlier codec"); }
        catch(ProtocolException expected) {}
    }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
