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
import calcite.wire.ScalarItemStacks.WritableBook;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class StockBookTest {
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
                "default-write",stack("writable_book","{\"writable_book_content\":{}}"),
                "remove-write",stack("writable_book","{\"!writable_book_content\":{}}"),
                "override-write",stack("paper","{\"writable_book_content\":{}}"),
                "filtered-pages",stack("writable_book","""
                        {"writable_book_content":{"pages":["short",{"raw":"raw","filtered":"f"}]}}
                        """),
                "written",stack("written_book","""
                        {"written_book_content":{"title":{"raw":"t","filtered":"F"},"author":"a","generation":2,
                            "pages":["p",{"raw":"r","filtered":"f"}],"resolved":true}}
                        """),
                "written-empty",stack("written_book","{\"written_book_content\":{\"title\":\"\",\"author\":\"\"}}"));
        int count = 0;
        try(var fixture = StockBookTest.class.getResourceAsStream("stock-book-native-26.4.1.tsv")) {
            if(fixture == null) throw new AssertionError("missing original book capture");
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
                equal(f[2],HEX.formatHex(StockItemData.toClientboundStack(restored.stack(),true)),row);
                count++;
            }
        }
        equal(inputs.size(),count,"native captures");
        equal(57,ITEMS.componentId(Component.WRITABLE_BOOK),"writable book ID");
        equal(58,ITEMS.componentId(Component.WRITTEN_BOOK),"written book ID");
        equal(WritableBook.EMPTY,ITEMS.item(StockItemData.id("minecraft:writable_book")).defaults().get(Component.WRITABLE_BOOK),"writable default");
        equal(null,ITEMS.item(StockItemData.id("minecraft:written_book")).defaults().get(Component.WRITTEN_BOOK),"written default absent");

        var invalid = stack("paper","{\"written_book_content\":{\"title\":\"t\"}}").to("wire");
        equal(null,invalid.unsupported(),"missing author is an original diagnostic");
        equal(Map.of("error","No key author in MapLike[{\"title\":\"t\"}] missed input: {\"written_book_content\":{\"title\":\"t\"}}",
                "partial",true),invalid.output(),"missing author text");
        var tooLong = stack("paper","{\"writable_book_content\":{\"pages\":[\"x"+"x".repeat(1024)+"\"]}}").to("hash");
        equal(null,tooLong.unsupported(),"writable length is an original diagnostic");
        if(!(tooLong.output().get("error") instanceof String reason) || !reason.contains("too long: 1025, expected range [0-1024]"))
            throw new AssertionError("missing writable page length diagnostic");
        var wide = stack("paper","{\"written_book_content\":{\"title\":\"t\",\"author\":\"a\",\"pages\":[\""+"あ".repeat(22000)+"\"]}}");
        if(wide.to("nbt").unsupported() == null) throw new AssertionError("page outside saved NBT string size");
        var styled = stack("written_book","""
                {"written_book_content":{"title":"t","author":"a","pages":[{"text":"n","bold":true}]}}
                """);
        var styledResult=styled.to("wire");
        equal(Map.of("empty",false),styledResult.output(),"native passive styled book");
        equal("01f50a01003a017400016100010a0800047465787400016e010004626f6c6401000000",
                java.util.HexFormat.of().formatHex(styledResult.data().getFirst()),"native styled page bytes");

        var nbt = (CompoundTag)SnbtInspection.parse("""
                {id:"writable_book",components:{writable_book_content:{pages:["a"]}}}
                """,false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED,StockItemData.fromSaved(nbt).status(),"ordinary saved codec is unchanged");
        var stack = StockItemData.fromSaved(nbt,true).stack();
        rejects(()->StockItemData.toSaved(stack));
        rejects(()->ITEMS.stockHiveCodec().write(new PacketWriter(),stack));
        rejects(()->ITEMS.writeCreative((short)0,stack));
        System.out.println("Stock books: six exact native title/page wire, NBT and hash captures; bounds and earlier codecs verified.");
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
        try { action.run(); throw new AssertionError("book text accepted by an earlier codec"); }
        catch(ProtocolException expected) {}
    }

    private static void equal(Object want,Object got,String row) {
        if(!Objects.equals(want,got)) throw new AssertionError(row+" expected "+want+", got "+got);
    }
}
