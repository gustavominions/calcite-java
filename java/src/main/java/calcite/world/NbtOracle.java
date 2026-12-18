package calcite.world;

import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Detached read/print/write oracle with deliberately separate limits from live NBT. */
public final class NbtOracle {
    private NbtOracle() {}
    public record Result(Map<String,Object> output,List<byte[]> data) {}

    public static Result run(Map<String,Object> input,List<byte[]> incoming) throws IOException {
        String from = input.get("from") instanceof String value ? value : "";
        Tag tag;
        try {
            tag = switch (from) {
                case "snbt","snbt_any" -> {
                    if (!(input.get("snbt") instanceof String text)) throw new IllegalArgumentException("`snbt` must be a string");
                    yield SnbtInspection.parse(text,from.equals("snbt"));
                }
                case "binary" -> {
                    if (incoming.size() != 1) throw new IllegalArgumentException("`binary` takes one blob");
                    yield NbtInspection.read(incoming.getFirst());
                }
                default -> throw new IllegalArgumentException("unknown `from`: `" + from + "`");
            };
        } catch (NbtInspection.Error rejected) {
            return new Result(rejected.description(),List.of());
        }

        var out = new LinkedHashMap<String,Object>();
        out.put("snbt",NbtInspection.print(tag));
        out.put("type",tag.type());
        byte[] network;
        try {
            network = NbtInspection.write(tag,false);
            out.put("network","ok");
        } catch (UTFDataFormatException tooLong) {
            network = new byte[0];
            out.put("network",Map.of("exception","UTFDataFormatException","error",tooLong.getMessage()));
        }
        return new Result(out,List.of(network,NbtInspection.write(tag,true)));
    }
}
