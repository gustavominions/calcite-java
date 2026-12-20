package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockItemWireDiagnostic;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockDetachedWireRejectionTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final int STONE = StockItemData.id("minecraft:stone");

    public static void main(String[] args) throws Exception {
        var truncated = new PacketWriter().varInt(1).u8(0x80);
        rejects(truncated, "java.lang.IndexOutOfBoundsException: readerIndex(2)");
        rejects(new PacketWriter().varInt(1).varInt(ITEMS.itemCount() + 1),
                "java.lang.IllegalArgumentException: No value with id ");
        rejects(header(0, 1).varInt(ITEMS.componentCount() + 1),
                "java.lang.IllegalArgumentException: No value with id ");
        var negative = header(-4, 2);
        rejects(negative, "java.lang.NegativeArraySizeException: -2");
        try {
            StockItemData.fromClientboundStack(new PacketReader(negative.toByteArray()));
            throw new AssertionError("plain stock codec accepted invalid patch");
        } catch (ProtocolException expected) {
            check(StockItemWireDiagnostic.message(expected) == null, "detached diagnostic leaked into plain codec");
        }

        int child = ITEMS.componentId(ScalarItemStacks.Component.CHARGED_PROJECTILES);
        rejects(header(1, 0).varInt(child).varInt(1).varInt(STONE).varInt(0).varInt(0).varInt(0),
                "java.lang.IllegalStateException: Item must be non-empty");

        int repair = ITEMS.componentId(ScalarItemStacks.Component.REPAIRABLE);
        rejects(header(1, 0).varInt(repair).varInt(-3), "java.lang.IllegalArgumentException: Illegal Capacity: -4");
        rejects(header(1, 0).varInt(repair).varInt(0).string("minecraft:missing_example_tag", 64),
                "java.util.NoSuchElementException: No value present");
        var named = header(1, 0).varInt(repair).varInt(0).string("minecraft:repairs_iron_armor", 64);
        var shorthand = header(1, 0).varInt(repair).varInt(0).string(":repairs_iron_armor", 64);
        var decoded = probe(shorthand, "wire");
        check(decoded.unsupported() == null && decoded.data().size() == 1
                && Arrays.equals(named.toByteArray(), decoded.data().getFirst()), "stock tag alias was not canonicalized");

        int frog = ITEMS.componentId(ScalarItemStacks.Component.FROG_VARIANT);
        for (int id : List.of(-1, 1000))
            rejects(header(1, 0).varInt(frog).varInt(id), "java.lang.IllegalArgumentException: No value with id " + id);
        int painting = ITEMS.componentId(ScalarItemStacks.Component.PAINTING_VARIANT);
        rejects(header(1, 0).varInt(painting).varInt(1000), "java.lang.IllegalArgumentException: No value with id 999");
        check(probe(header(1, 0).varInt(painting).varInt(0), "nbt").unsupported() != null, "inline painting misclassified");
        int horse = ITEMS.componentId(ScalarItemStacks.Component.HORSE_VARIANT);
        check(probe(header(1, 0).varInt(horse).varInt(1000), "nbt").output().equals(Map.of("empty", false)),
                "ordinary enum confused with an unknown registry entry");

        int container = ITEMS.componentId(ScalarItemStacks.Component.CONTAINER);
        rejects(header(1, 0).varInt(container).varInt(-2), "java.lang.IllegalArgumentException: Illegal Capacity: -2");
        rejects(header(1, 0).varInt(container).varInt(257), "257 elements exceeded max size of: 256");
        rejects(header(1, 0).varInt(container).varInt(2).bool(false),
                "java.lang.IndexOutOfBoundsException: readerIndex(");
        rejects(header(1, 0).varInt(container).varInt(1).bool(true).varInt(19999),
                "java.lang.IllegalArgumentException: No value with id 19999");

        int explosion = ITEMS.componentId(ScalarItemStacks.Component.FIREWORK_EXPLOSION);
        var marker = header(1, 0).varInt(explosion).varInt(0).varInt(1);
        int offset = marker.toByteArray().length;
        for (int n = 0; n < 4; n++) {
            var frame = new PacketWriter().raw(marker.toByteArray()).raw(new byte[n]);
            rejects(frame, "java.lang.IndexOutOfBoundsException: readerIndex(" + offset
                    + ") + length(4) exceeds writerIndex(" + (offset + n) + ")");
            try {
                StockItemData.fromClientboundStack(new PacketReader(frame.toByteArray()));
                throw new AssertionError("plain codec accepted an incomplete color");
            } catch (ProtocolException expected) {
                check(StockItemWireDiagnostic.message(expected) == null, "detached palette error on plain codec");
            }
        }
        var manyColors = header(1, 0).varInt(explosion).varInt(0).varInt(257);
        check(probe(manyColors, "wire").unsupported() != null, "color list budget was relaxed");
        int custom = ITEMS.componentId(ScalarItemStacks.Component.CUSTOM_DATA);
        for (String text : List.of("x", "second_example")) {
            String quoted = "\"" + text + "\"";
            var field = NbtCodec.writeNetwork(new NbtCodec.StringTag(text));
            var frame = header(1, 0).varInt(custom).raw(field);
            var error = "io.netty.handler.codec.DecoderException: Failed to decode: Failed to parse either. "
                    + "First: Not a compound tag: " + quoted + "; Second: Expected compound tag, got " + quoted + " " + quoted;
            for (String to : List.of("nbt", "wire", "hash")) {
                var result = probe(frame, to);
                check(result.unsupported() == null && result.data().isEmpty() && result.output().equals(Map.of("error", error)),
                        "custom data " + to + ": " + result.output());
            }
            try {
                StockItemData.fromClientboundStack(new PacketReader(frame.toByteArray()));
                throw new AssertionError("plain stock codec accepted a string tag");
            } catch (ProtocolException expected) {
                check(StockItemWireDiagnostic.customData(expected) == null, "plain codec emitted a detached diagnostic");
            }
            int bucket = ITEMS.componentId(ScalarItemStacks.Component.BUCKET_ENTITY_DATA);
            check(probe(header(1, 0).varInt(bucket).raw(field), "wire").unsupported() != null, "bucket data misclassified");
        }
        for (String outside : List.of("{key:1}", "a".repeat(257))) {
            var frame = header(1, 0).varInt(custom).raw(NbtCodec.writeNetwork(new NbtCodec.StringTag(outside)));
            check(probe(frame, "nbt").unsupported() != null, "non-error or out-of-budget tag was claimed");
        }
        check(probe(header(1, 0).varInt(custom).u8(8).u8(0), "wire").unsupported() != null, "truncated tag claimed");
        var large = new PacketWriter().varInt(100).varInt(STONE).varInt(0).varInt(0);
        check(probe(large, "wire").unsupported() != null, "detached count limit was relaxed");
        var mixed = header(-1, 1).varInt(ITEMS.componentId(ScalarItemStacks.Component.LORE));
        check(probe(mixed, "wire").unsupported() != null, "detached mixed-sign patch counts were admitted");
        System.out.println("bounded wire headers and stock registry references");
    }

    private static PacketWriter header(int added, int removed) {
        return new PacketWriter().varInt(1).varInt(STONE).varInt(added).varInt(removed);
    }

    private static ItemsStockOracle.Result probe(PacketWriter frame, String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from", "wire", "to", to), List.of(frame.toByteArray()));
    }

    private static void rejects(PacketWriter frame, String expected) throws Exception {
        for (String to : List.of("wire", "nbt", "hash")) {
            var result = probe(frame, to);
            check(result.unsupported() == null && result.data().isEmpty()
                    && result.output().get("error") instanceof String message && message.startsWith(expected), expected);
        }
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
