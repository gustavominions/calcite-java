package calcite.world;

// Item read hooks from pinned Calcite datafix/names.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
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
