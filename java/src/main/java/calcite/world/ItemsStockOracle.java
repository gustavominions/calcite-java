package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PacketReader;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemWireDiagnostic;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Opt-in stock scalar subset of published items v1. Unsupported cases are not successful results. */
public final class ItemsStockOracle {
    private static final int TEXT_LIMIT = 64 << 10, STOCK_WIRE_LIMIT = 64 << 10;
    private static final ScalarItemStacks REGISTRY = ScalarItemStacks.builtin();
    private static final Map<Integer, String> NAMES = names();

    private ItemsStockOracle() {}

    public record Result(String unsupported, Map<String, Object> output, List<byte[]> data) {
        static Result no(String reason) { return new Result(reason, Map.of(), List.of()); }
        static Result yes(Map<String,Object> output, List<byte[]> data) { return new Result(null, output, data); }
    }

    public static Result run(Map<String,Object> input, List<byte[]> incoming) throws IOException {
        if (!(input.get("from") instanceof String from) || !(input.get("to") instanceof String to)
                || !List.of("wire", "json", "snbt").contains(from) || !List.of("nbt", "wire", "hash").contains(to)) {
            return Result.no("unsupported items source or output form");
        }
        Stack stack;
        var fields = new LinkedHashMap<String,Object>();
        try {
            if (from.equals("wire")) {
                if (incoming.size() != 1 || incoming.getFirst().length > STOCK_WIRE_LIMIT) return Result.no("stock stack byte budget");
                var r = new PacketReader(incoming.getFirst());
                stack = StockItemData.fromClientboundStack(r, true);
                if (r.remaining() != 0) fields.put("left", r.remaining());
            } else {
                if (!(input.get("value") instanceof String text) || text.length() > TEXT_LIMIT || !incoming.isEmpty()) {
                    return Result.no("stock stack document input budget");
                }
                StockItemData.Read decoded;
                if (from.equals("json")) {
                    Object json;
                    try { json = JsonReader.parseDocument(text); }
                    catch (IllegalArgumentException malformed) { return Result.no("item JSON is not parsed"); }
                    if (!(json instanceof Map<?,?> map)) {
                        return Result.yes(Map.of("error", "Not a JSON object: " + StockItemData.display(json, false), "partial", false), List.of());
                    }
                    decoded = StockItemData.fromOracleFields(map, false);
                } else {
                    NbtCodec.Tag tag;
                    try { tag = SnbtInspection.parse(text, false); }
                    catch (NbtInspection.Error malformed) { return Result.no("item SNBT is not parsed"); }
                    if (!(tag instanceof CompoundTag compound)) {
                        return Result.yes(Map.of("error", "Not a map: " + NbtInspection.print(tag), "partial", false), List.of());
                    }
                    decoded = StockItemData.fromOracleFields(compound.children(), true);
                }
                switch (decoded.status()) {
                    case UNSUPPORTED -> { return Result.no(decoded.diagnostic()); }
                    case INVALID -> { return Result.yes(Map.of("error", decoded.diagnostic(), "partial", decoded.partial()), List.of()); }
                    case OK -> stack = decoded.stack();
                    default -> throw new IllegalStateException("unclassified stack result");
                }
            }
            fields.put("empty", stack == null);
            if (to.equals("wire")) return Result.yes(fields, List.of(StockItemData.toClientboundStack(stack, true)));
            if (stack == null) return Result.yes(fields, List.of());
            if (to.equals("nbt")) {
                String error=StockItemData.encodingError(stack);
                if(error!=null) {
                    fields.put("write_error",error);
                    return Result.yes(fields,List.of());
                }
                return Result.yes(fields, List.of(NbtCodec.writeNetwork(StockItemData.toSaved(stack, true))));
            }
            var hash = StockItemData.hashVisible(stack, true);
            var added = new TreeMap<String, Object>();
            for (var e : hash.added().entrySet()) added.put(NAMES.get(e.getKey()), e.getValue());
            for (var change : stack.patch()) {
                if(change.value()!=null) {
                    String error=StockItemData.encodingError(change.component(),change.value());
                    if(error!=null)added.put(change.component().key(),"error: "+error);
                }
                if (!change.component().wireOnly() || change.value() == null) continue;
                String key = change.component().key();
                added.put(key,"error: Component of type " + key + " is not encodable");
            }
            var removed = new ArrayList<String>();
            for (Integer id : hash.removed()) removed.add(NAMES.get(id));
            removed.sort(null);
            fields.put("hash", Map.of("item", StockItemData.name(hash.item()), "count", hash.count(), "added", added, "removed", removed));
            return Result.yes(fields, List.of());
        } catch (ProtocolException outsideStock) {
            String diagnostic = StockItemWireDiagnostic.message(outsideStock);
            var rejected = StockItemWireDiagnostic.customData(outsideStock);
            if (rejected != null) {
                String why = StockItemData.customDataDiagnostic(rejected);
                if (why != null) diagnostic = "io.netty.handler.codec.DecoderException: Failed to decode: "
                        + why + " " + NbtInspection.print(rejected);
            }
            if (diagnostic != null) return Result.yes(Map.of("error", diagnostic), List.of());
            return Result.no("stock item codec cannot represent this case");
        } catch (NumberFormatException outsideStock) {
            return Result.no("stock item codec cannot represent this case");
        }
    }

    private static Map<Integer, String> names() {
        var components = new LinkedHashMap<Integer, String>();
        for (Component c : Component.values()) components.put(REGISTRY.componentId(c), c.key());
        return Map.copyOf(components);
    }
}
