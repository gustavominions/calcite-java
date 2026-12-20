package calcite.world;

// Item read hooks from pinned Calcite datafix/names.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Names the entity payload an old item actually owns in its source schema. */
final class HistoricalItemNames {
    private HistoricalItemNames() {}

    static String block(String item,int schema) {
        return schema < 704 ? HistoricalEarlyTables.ITEM_TO_TILE.get(item) : Holder.TABLES.block().get(item);
    }

    static String entity(String item,int schema) {
        return schema < 705 ? HistoricalEarlyTables.ITEM_TO_ENTITY.get(item) : Holder.TABLES.entity().get(item);
    }

    /** A write-and-read fix visits the old item hook without componentizing its remainder. */
    static Tag reread(Tag raw,int schema,boolean riders,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical item names exceed depth budget");
        if (raw instanceof ListTag list) {
            var values = ChunkSidecarNbt.elements(list);
            var fixed = values.stream().map(v -> reread(v,schema,riders,depth + 1)).toList();
            return fixed.equals(values) ? raw : ChunkSidecarNbt.mixedList(fixed);
        }
        if (!(raw instanceof CompoundTag owner) || owner.children().containsKey("calcite:unread")) return raw;
        var fields = new LinkedHashMap<>(owner.children());
        if (fields.get("id") instanceof StringTag name && fields.containsKey("Count")
                && fields.get("tag") instanceof CompoundTag stackTag) {
            String item = name.value();
            if (item.startsWith(":")) item = "minecraft" + item;
            else if (item.indexOf(':') < 0 && !item.equals("DUMMY")) item = "minecraft:" + item;
            var tag = new LinkedHashMap<>(stackTag.children());
            String block = block(item,schema), entity = entity(item,schema);
            if (block != null && tag.get("BlockEntityTag") instanceof CompoundTag data)
                tag.put("BlockEntityTag",named(data,block));
            if (entity != null && tag.get("EntityTag") instanceof CompoundTag data && !data.children().containsKey("id"))
                tag.put("EntityTag",named(data,entity));
            fields.put("tag",new CompoundTag(tag));
        }
        fields.replaceAll((key,value) -> {
            if (key.startsWith("calcite:") || key.equals("Equipment") && schema >= 100
                    || key.equals("Riding") && (schema >= 135 || !riders) || key.equals("Passengers") && !riders)
                return value;
            return reread(value,schema,riders,depth + 1);
        });
        return fields.equals(owner.children()) ? raw : new CompoundTag(fields);
    }

    private static CompoundTag named(CompoundTag data,String id) {
        var fields = new LinkedHashMap<>(data.children());
        fields.put("id",new StringTag(id));
        return new CompoundTag(fields);
    }

    private record Tables(Map<String,String> block,Map<String,String> entity) {
        static Tables read() {
            try (var source = HistoricalItemNames.class.getResourceAsStream("/calcite/world/legacy-item-tag-names.tsv")) {
                if (source == null) throw new IOException("missing historical item tag name table");
                try (var reader = new BufferedReader(new InputStreamReader(source,StandardCharsets.UTF_8))) {
                    var block = new HashMap<String,String>();
                    var entity = new HashMap<String,String>();
                    for (String row; (row = reader.readLine()) != null;) {
                        if (row.isBlank() || row.startsWith("#")) continue;
                        String[] columns = row.split("\t",-1);
                        if (columns.length != 3 || columns[1].isEmpty() || columns[2].isEmpty())
                            throw new IOException("invalid historical item tag name");
                        Map<String,String> target = switch (columns[0]) {
                            case "block" -> block;
                            case "entity" -> entity;
                            default -> throw new IOException("invalid historical item tag name type");
                        };
                        if (target.put("minecraft:" + columns[1],"minecraft:" + columns[2]) != null)
                            throw new IOException("duplicate historical item tag name");
                    }
                    return new Tables(Map.copyOf(block),Map.copyOf(entity));
                }
            } catch (IOException bad) { throw new ExceptionInInitializerError(bad); }
        }
    }

    private static final class Holder { static final Tables TABLES = Tables.read(); }
}
