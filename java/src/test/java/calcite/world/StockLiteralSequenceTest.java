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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class StockLiteralSequenceTest {
    private static final HexFormat HEX = HexFormat.of();

    private record Sample(String from,String text,List<byte[]> in) {
        Sample(String from,String text) { this(from,text,List.of()); }

        ItemsStockOracle.Result to(String to) throws Exception {
            return ItemsStockOracle.run(Map.of("from",from,"value",text,"to",to),in);
        }
    }

    public static void main(String[] args) throws Exception {
        var inputs = Map.ofEntries(
                Map.entry("siblings",name("[\"A\",\"B\",\"\"]")),
                Map.entry("one",name("[\"only\"]")),
                Map.entry("explicit",name("{\"text\":\"first\",\"extra\":[\"second\"]}")),
                Map.entry("no-extra",name("{\"text\":\"empty siblings\",\"extra\":[]}")),
                Map.entry("snbt-siblings",snbt("[\"a\",\"b\"]")),
                Map.entry("boolean",name("true")),
                Map.entry("empty",snbt("[]")),
                Map.entry("partial",snbt("[\"a\",5]")),
                Map.entry("all-bad",name("[5,false]")),
                Map.entry("lore-partial",new Sample("json","{\"id\":\"paper\",\"components\":{\"lore\":[\"kept\",41]}}")),
                Map.entry("not-text",name("{\"text\":5}")));
        var finalWires = new HashMap<String,byte[]>();
        int count = 0;
        try(var source = StockLiteralSequenceTest.class.getResourceAsStream("stock-literal-sequences-native-26.4.1.tsv")) {
            if(source == null) throw new AssertionError("missing original stock text captures");
            for(String row : new String(source.readAllBytes(),StandardCharsets.UTF_8).lines().toList()) {
                var f = row.split("\t",4);
                var sample = Objects.requireNonNull(inputs.get(f[0]));
                var expected = nativeJson(JsonReader.parseDocument(f[3]));
                var got = sample.to(f[1]);
                equal(null,got.unsupported(),row);
                equal(expected,got.output(),row);
                var payloads = got.data().stream().map(HEX::formatHex).toList();
                equal(f[2].equals("-") ? List.of() : List.of(f[2]),payloads,row);
                if (f[1].equals("wire") && !got.data().isEmpty()) {
                    var next = got.data().getFirst();
                    finalWires.put(f[0],next);
                    var roundTrip = new Sample("wire","",List.of(next)).to("wire");
                    equal(payloads,roundTrip.data().stream().map(HEX::formatHex).toList(),row);
                }
                if (!f[1].equals("wire") && finalWires.containsKey(f[0])) {
                    var replay = new Sample("wire","",List.of(finalWires.get(f[0]))).to(f[1]);
                    equal(null,replay.unsupported(),row);
                    equal(expected,replay.output(),row);
                    equal(payloads,replay.data().stream().map(HEX::formatHex).toList(),row);
                }
                if (f[1].equals("nbt") && !got.data().isEmpty()) {
                    var reader = new PacketReader(got.data().getFirst());
                    var tag = (CompoundTag)NbtCodec.readNetwork(reader,NbtCodec.DEFAULT_LIMITS);
                    reader.finish();
                    var restored = StockItemData.fromSaved(tag,true);
                    equal(StockItemData.Read.DecodedStatus.OK,restored.status(),row);
                    equal(HEX.formatHex(finalWires.get(f[0])),HEX.formatHex(StockItemData.toClientboundStack(restored.stack(),true)),row);
                }
                count++;
            }
        }
        equal(inputs.size()*3,count,"native vectors");
        var registry = ScalarItemStacks.builtin();
        var label = registry.stockLabelCodec().read(new PacketReader(finalWires.get("siblings")));
        var value = (ScalarItemStacks.ItemLiteral)registry.effective(label,Component.CUSTOM_NAME);
        equal(new ScalarItemStacks.ItemLiteral("A",List.of("B","")),value,"literal siblings survive slot decode");
        rejects(()->StockItemData.toSaved(label));
        rejects(()->registry.stockPotionCodec().write(new PacketWriter(),label));
        rejects(()->registry.stockLiteralCodec().write(new PacketWriter(),label));
        rejects(()->registry.writeCreative((short)0,label));
        var nested = name("[\"a\",[\"b\",\"c\"]]").to("wire");
        if(nested.unsupported() == null) throw new AssertionError("nested sequences outside projection");
        System.out.println("Stock literal sequences: exact native text bytes, hashes and shape errors; older codecs unchanged.");
    }

    private static Sample name(String text) { return new Sample("json","{\"id\":\"paper\",\"components\":{\"custom_name\":"+text+"}}"); }

    private static Sample snbt(String text) { return new Sample("snbt","{id:paper,components:{custom_name:"+text+"}}"); }

    private static Object nativeJson(Object value) {
        if(value instanceof NumberToken token) return Integer.parseInt(token.text());
        if(value instanceof List<?> list) {
            var out = new ArrayList<>();
            for(var child : list) out.add(nativeJson(child));
            return out;
        }
        if(value instanceof Map<?,?> map) {
            var out = new HashMap<>();
            map.forEach((key,child)->out.put(key,nativeJson(child)));
            return out;
        }
        return value;
    }

    @FunctionalInterface private interface Action { void run() throws Exception; }
    private static void rejects(Action action) throws Exception {
        try { action.run(); throw new AssertionError("siblings accepted by an earlier projection"); }
        catch(ProtocolException expected) {}
    }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
