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
import calcite.wire.ScalarItemStacks.PotionValue;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class StockPotionTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();

    private record Sample(String from,String text,List<byte[]> blobs) {
        Sample(String from,String text) { this(from,text,List.of()); }
        ItemsStockOracle.Result to(String format) throws Exception {
            return ItemsStockOracle.run(Map.of("from",from,"value",text,"to",format),blobs);
        }
    }

    public static void main(String[] args) throws Exception {
        var cases = Map.of(
                "same",json("potion","{}"),
                "remove",new Sample("json","{\"id\":\"potion\",\"components\":{\"!potion_contents\":{}}}"),
                "added",json("paper","""
                        {"custom_effects":[{"id":"speed","duration":100,"amplifier":1},
                            {"id":"slowness","show_particles":false,"ambient":true}]}
                        """),
                "hidden",json("potion","""
                        {"custom_effects":[{"id":"luck","duration":-1,"amplifier":2,
                            "hidden_effect":{"duration":20,"amplifier":1,"hidden_effect":{"duration":40}}}]}
                        """),
                "nbt-flags",new Sample("snbt","""
                        {id:"minecraft:potion",components:{potion_contents:{custom_effects:[{
                            id:"minecraft:regeneration",amplifier:-1b,duration:20s,show_icon:1b,show_particles:0b}]}}}
                        """),
                "wire-hidden",wire("018f0a0100360000011902140001010101280001010000"));
        int count = 0;
        try(var fixture = StockPotionTest.class.getResourceAsStream("stock-potion-native-26.4.1.tsv")) {
            if(fixture == null) throw new AssertionError("missing original potion capture");
            for(String row : new String(fixture.readAllBytes(),StandardCharsets.UTF_8).lines().toList()) {
                var f = row.split("\t",5);
                equal("V",f[0],row);
                var source = Objects.requireNonNull(cases.get(f[1]));
                var canonicalWire = wire(f[2]);
                for(var sample : List.of(source,canonicalWire)) {
                    payload(f[2],sample.to("wire"),row);
                    payload(f[3],sample.to("nbt"),row);
                    var expected = (Map<?,?>)JsonReader.parseDocument(f[4]);
                    var hashed = (Map<?,?>)expected.get("hash");
                    var added = new TreeMap<String,Integer>();
                    ((Map<?,?>)hashed.get("added")).forEach((k,v)->added.put((String)k,number(v)));
                    var want = Map.of("empty",false,"hash",Map.of("count",number(hashed.get("count")),
                            "item",hashed.get("item"),"added",added,"removed",hashed.get("removed")));
                    var got = sample.to("hash");
                    equal(null,got.unsupported(),row);
                    equal(want,got.output(),row);
                }
                var bytes = new PacketReader(HEX.parseHex(f[3]));
                var nbt = (CompoundTag)NbtCodec.readNetwork(bytes,NbtCodec.DEFAULT_LIMITS);
                bytes.finish();
                var read = StockItemData.fromSaved(nbt,true);
                equal(StockItemData.Read.DecodedStatus.OK,read.status(),row);
                equal(f[2],HEX.formatHex(StockItemData.toClientboundStack(read.stack(),true)),row);
                count++;
            }
        }
        equal(cases.size(),count,"capture count");
        equal(54,ITEMS.componentId(Component.POTION_CONTENTS),"component ID");
        int defaults = 0;
        for(int i=0;i<ITEMS.itemCount();i++) if(ITEMS.item(i).defaults().get(Component.POTION_CONTENTS) == PotionValue.EMPTY) defaults++;
        equal(4,defaults,"stock empty potion defaults");

        for(String unrelated : List.of("{\"potion\":\"minecraft:water\"}","{\"custom_color\":4}",
                "{\"custom_name\":\"name\"}","{\"custom_effects\":[{\"id\":\"w:unknown\"}]}",
                "{\"custom_effects\":[{\"id\":\"luck\",\"hidden_effect\":{\"duration\":\"bad\"}}]}")) {
            if(json("potion",unrelated).to("wire").unsupported() == null) throw new AssertionError("unsupported potion accepted");
        }

        var nbt = (CompoundTag)SnbtInspection.parse("""
                {id:"potion",components:{potion_contents:{custom_effects:[{id:"luck"}]}}}
                """,false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSaved(nbt).status(),"ordinary saved allowlist");
        var stack = StockItemData.fromSaved(nbt,true).stack();
        rejects(()->StockItemData.toSaved(stack));
        rejects(()->ITEMS.slotCodec().write(new PacketWriter(),stack));
        rejects(()->ITEMS.stockFoodCodec().write(new PacketWriter(),stack));
        rejects(()->ITEMS.writeCreative((short)0,stack));
        System.out.println("Stock custom potions: six pinned native wire/NBT/hash captures and four empty stock prototypes.");
    }

    private static Sample json(String item,String contents) {
        return new Sample("json","{\"id\":\""+item+"\",\"components\":{\"potion_contents\":"+contents+"}}");
    }

    private static Sample wire(String hex) { return new Sample("wire","",List.of(HEX.parseHex(hex))); }

    private static int number(Object value) { return Integer.parseInt(((NumberToken)value).text()); }

    private static void payload(String want,ItemsStockOracle.Result got,String row) {
        equal(null,got.unsupported(),row);
        equal(Map.of("empty",false),got.output(),row);
        equal(1,got.data().size(),row);
        equal(want,HEX.formatHex(got.data().getFirst()),row);
    }

    @FunctionalInterface private interface Action { void run() throws Exception; }
    private static void rejects(Action action) throws Exception {
        try { action.run(); throw new AssertionError("potion unexpectedly accepted by an existing codec"); }
        catch(ProtocolException expected) {}
    }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
