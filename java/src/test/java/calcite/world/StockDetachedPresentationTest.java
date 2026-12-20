package calcite.world;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class StockDetachedPresentationTest {
    public static void main(String[] args) throws Exception {
        var items = ScalarItemStacks.builtin();
        int paper = StockItemData.id("minecraft:paper");
        int rarity = items.componentId(ScalarItemStacks.Component.RARITY);
        byte[] unknownRarity = new PacketWriter().varInt(1).varInt(paper).varInt(1).varInt(0)
                .varInt(rarity).varInt(-17).toByteArray();
        check(Arrays.equals(payload(wire(unknownRarity, "wire")), payload(json("{}", "wire"))), "rarity falls back to common");
        refuses(() -> items.stockPresentationCodec().read(new PacketReader(unknownRarity)));

        for (String vector : List.of("[B;2b,4b,6b]", "[I;2,4,6]", "[L;2L,4L,6L]")) {
            check(Arrays.equals(payload(doc("snbt", "{id:paper,components:{dyed_color:" + vector + "}}", "wire")),
                    payload(json("{\"dyed_color\":[2,4,6]}", "wire"))), "typed dye vector " + vector);
        }

        String line = "\"an ordinary line\"";
        String lore = String.join(",", Collections.nCopies(256, line));
        byte[] loreWire = payload(json("{\"lore\":[" + lore + "]}", "wire"));
        check(Arrays.equals(loreWire, payload(wire(loreWire, "wire"))), "full detached lore round trip");
        refuses(() -> StockItemData.fromClientboundStack(new PacketReader(loreWire)));
        var excess = json("{\"lore\":[" + lore + "," + line + "]}", "nbt");
        check(excess.unsupported() == null && excess.output().get("error").toString().startsWith("List is too long: 257"),
                "detached lore bound");

        var tooltip = "{\"tooltip_display\":{\"hidden_components\":[\"lore\",\"damage\",\"lore\"]}}";
        var distinct = "{\"tooltip_display\":{\"hidden_components\":[\"lore\",\"damage\"]}}";
        check(Arrays.equals(payload(json(tooltip, "wire")), payload(json(distinct, "wire"))), "tooltip distinct order");
        var glint = json("{\"enchantment_glint_override\":null}", "nbt");
        check(glint.unsupported() == null && glint.output().get("error").toString().startsWith("Not a boolean: null"),
                "bad glint type");
        var shape = json("{\"firework_explosion\":{\"shape\":\"unknown\"}}", "nbt");
        check(shape.unsupported() == null && shape.output().get("error").toString().startsWith("Unknown element name: unknown"),
                "bad firework shape");
        for (String to : List.of("nbt","hash")) {
            customDataError("[1]",to,"Not a compound tag: [1]; Second: Not a string");
            customDataError("\"{a:\"",to,
                    "Not a compound tag: \"{a:\"; Second: Expected a valid unquoted string at position 3: {a:<--[HERE]");
        }
        check(doc("snbt","{id:paper,components:{bucket_entity_data:[1]}}","nbt").unsupported()!=null,
                "bucket data stays outside this diagnostic");
        System.out.println("detached presentation defaults, wire lore, and typed rgb");
    }

    private static void customDataError(String value,String to,String message) throws Exception {
        String patch="{custom_data:"+value+"}";
        var bad=doc("snbt","{id:paper,components:"+patch+"}",to);
        check(bad.unsupported()==null && bad.output().get("partial").equals(true)
                && bad.output().get("error").equals("Failed to parse either. First: "+message+" missed input: "+patch),
                "bad detached custom_data "+bad);
    }

    private static ItemsStockOracle.Result doc(String from, String value, String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from", from, "value", value, "to", to), List.of());
    }

    private static ItemsStockOracle.Result json(String components, String to) throws Exception {
        return doc("json", "{\"id\":\"paper\",\"components\":" + components + "}", to);
    }

    private static ItemsStockOracle.Result wire(byte[] value, String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from", "wire", "to", to), List.of(value));
    }

    private static byte[] payload(ItemsStockOracle.Result result) {
        check(result.unsupported() == null && result.data().size() == 1, "expected a supported payload");
        return result.data().getFirst();
    }

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    @FunctionalInterface private interface Read { void run() throws Exception; }
    private static void refuses(Read read) throws Exception {
        try { read.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError("earlier codec accepted detached input");
    }
}
