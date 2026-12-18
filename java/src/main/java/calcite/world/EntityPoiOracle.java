package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pinned entity/POI sidecar probe, before entities or points enter a live world. */
public final class EntityPoiOracle {
    private EntityPoiOracle() {}

    public static byte[] run(Map<String,Object> input) throws IOException {
        String op = text(input.get("op"), "op");
        var position = new ChunkPos(integer(input.get("x"), "x"), integer(input.get("z"), "z"));
        CompoundTag root = input.containsKey("snbt") ? ChunkSidecarNbt.snbt(text(input.get("snbt"), "snbt")) : null;
        var log = new ArrayList<EntityChunkData.Diagnostic>();
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        switch (op) {
            case "entities_load" -> {
                out.writeBoolean(root != null);
                if (root == null) break;
                var entities = EntityChunkData.readOracle(position, root);
                log.addAll(entities.diagnostics());
                out.writeByte(entities.placement().ordinal());
                if (entities.placement() == EntityChunkData.Placement.MISPLACED) {
                    out.writeInt(entities.storedAt().x());
                    out.writeInt(entities.storedAt().z());
                }
                out.writeInt(entities.entities().size());
                for (var entity : entities.entities()) writeTag(out, entity);
            }
            case "entities_save" -> {
                if (root == null) throw new IllegalArgumentException("`entities_save` takes `snbt`");
                out.writeBoolean(root.children().containsKey("Entities"));
                if (root.children().containsKey("Entities"))
                    writeTag(out, EntityChunkData.writeOracle(position,
                            root.children().get("Entities") instanceof ListTag list ? ChunkSidecarNbt.elements(list) : List.of()));
            }
            case "poi" -> {
                int min = integer(input.get("min_y"), "min_y");
                if ((min & 15) != 0) throw new IllegalArgumentException("`min_y` must be a multiple of 16");
                var poi = PoiChunkData.readOracle(min >> 4, integer(input.get("sections"), "sections"), root);
                log.addAll(poi.diagnostics());
                writeTag(out, PoiChunkData.writeCurrent(poi.chunk()));
            }
            default -> throw new IllegalArgumentException("no operation `" + op + "`");
        }
        var result = new ByteArrayOutputStream();
        var framed = new DataOutputStream(result);
        framed.writeInt(log.size());
        for (var line : log) {
            framed.writeByte(line.level());
            byte[] message = line.text().getBytes(StandardCharsets.UTF_8);
            framed.writeInt(message.length);
            framed.write(message);
        }
        bytes.writeTo(framed);
        return result.toByteArray();
    }

    private static void writeTag(DataOutputStream out, CompoundTag tag) throws IOException {
        final byte[] bytes;
        try { bytes = ChunkSidecarNbt.write(tag); }
        catch (IOException unencodable) { throw new IllegalArgumentException("chunk sidecar NBT exceeds encoding bounds", unencodable); }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static int integer(Object value, String key) {
        if (!(value instanceof Long number) || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE)
            throw new IllegalArgumentException("`" + key + "` must be a 32-bit integer");
        return number.intValue();
    }

    private static String text(Object value, String key) {
        if (!(value instanceof String text)) throw new IllegalArgumentException("`" + key + "` must be a string");
        return text;
    }
}
