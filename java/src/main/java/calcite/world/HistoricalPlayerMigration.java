package calcite.world;

// Typed player paths and recipe tables from pinned Calcite datafix (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Logical typed player datafix. It keeps the saved version and does not publish the record. */
public final class HistoricalPlayerMigration {
    private static final List<String> SLOTS = List.of("mainhand","offhand","feet","legs","chest","head","body","saddle");
    private static final int EARLY_END = 1343;
    // The player recipe book is read by each write after the 1022 schema.
    // Keys include subversions, matching the pinned datafix run.
    private static final int[] PLAYER_WRITE_KEYS = {
            11250,14512,14513,14514,14515,14516,14517,14560,14580,14600,14740,14750,
            14800,14830,14840,14860,14870,14880,14900,14940,15000,15020,15100,15150,
            18000,18020,18030,19040,19140,19170,19180,19280,19480,19530,19550,19630,
            21000,22090,25010,25050,25080,25090,25110,25111,25140,25160,25180,25230,
            25280,25290,25330,25350,25370,26800,26900,26910,26960,27000,27020,27170,
            28310,30860,30870,30900,30930,30940,30970,32090,33220,34380,34390,34391,
            34470,34480,35640,35641,35680,36830,36850,36920,38000,38030,38080,38081,
            38082,38090,38120,38130,38140,38180,38181,38182,38184,38185,38186,38200,
            38250,38280,38330,39380,39450,40540,40550,40590,40610,40640,40670,40680,
            40810,41730,41750,41760,41810,41870,42900,42910,42920,42930,42960,42990,
            43000,43010,43030,43060,43070,43120,43140,44200,44240,45350,45410,45480,
            46490,47630,48850,48880,49960,49961,50020,50070,50080,50120,50140,50160,51250
    };

    private HistoricalPlayerMigration() {}

    public static CompoundTag upgrade(CompoundTag root,int version,int target) {
        if (target > MinecraftProtocol.DATA_VERSION) throw new IllegalArgumentException("unrecognized player target version");
        if (version >= target) return root;
        int from = Math.max(99,version);
        if (from >= target) return root;
        var u = HistoricalEntityUuids.player(root,from,target);
        var a = HistoricalAttributeFix.upgrade(u,null,from,target);
        if (from < 3568 && target >= 3209)
            a = HistoricalEffectsFix.player(a,Math.max(3209,from),Math.min(3568,target));
        var fields = new LinkedHashMap<>(a.children());
        Number dimension = ChunkSidecarNbt.number(fields.get("Dimension"));
        if (crosses(from,target,2537) && dimension != null)
            fields.put("Dimension",new StringTag(switch (dimension.intValue()) {
                case -1 -> "minecraft:the_nether"; case 1 -> "minecraft:the_end"; default -> "minecraft:overworld";
            }));
        if (target >= 135) {
            if (fields.get("RootVehicle") instanceof CompoundTag vehicle) {
                var body = new LinkedHashMap<>(vehicle.children());
                field(body,"Entity",e -> playerEntity(e,from,target,135));
                fields.put("RootVehicle",new CompoundTag(body));
            }
            field(fields,"ender_pearls",v -> mapped(v,e -> playerEntity(e,from,target,135)));
        }
        if (target >= 1022) {
            for (String side : List.of("ShoulderEntityLeft","ShoulderEntityRight"))
                field(fields,side,e -> playerEntity(e,from,target,1022));
        }
        if (hasPlayerWrite(from,target)) field(fields,"recipeBook",r -> recipes(r,from,target));
        fields = new LinkedHashMap<>(inventory(new CompoundTag(fields),from,target).children());
        if (crosses(from,target,4303) && fields.containsKey("FallDistance"))
            fields.put("fall_distance",new DoubleTag(number(fields.remove("FallDistance")).floatValue()));
        if (crosses(from,target,4314)) {
            Tag sleeping = position(fields,"SleepingX","SleepingY","SleepingZ");
            if (sleeping != null) fields.put("sleeping_pos",sleeping);
            Tag bed = position(fields,"SpawnX","SpawnY","SpawnZ");
            if (bed != null) {
                var respawn = new LinkedHashMap<String,Tag>();
                respawn.put("pos",bed);
                rename(fields,respawn,"SpawnAngle","angle");
                rename(fields,respawn,"SpawnDimension","dimension");
                rename(fields,respawn,"SpawnForced","forced");
                fields.put("respawn",new CompoundTag(respawn));
            }
            if (fields.containsKey("enteredNetherPosition")) {
                Tag old = fields.remove("enteredNetherPosition");
                Map<String,Tag> coords = old instanceof CompoundTag xyz ? xyz.children() : Map.of();
                var values = List.of("x","y","z").stream().map(k -> new DoubleTag(number(coords.get(k)).doubleValue())).toList();
                fields.put("entered_nether_pos",new ListTag(6,new ArrayList<>(values)));
            }
        }
        if (crosses(from,target,4424) && fields.get("locator_bar_icon") instanceof CompoundTag icon) {
            var contents = new LinkedHashMap<>(icon.children());
            contents.put("style",new StringTag("minecraft:default"));
            fields.put("locator_bar_icon",new CompoundTag(contents));
        }
        if (crosses(from,target,4548) && fields.get("respawn") instanceof CompoundTag raw) {
            var respawn = new LinkedHashMap<>(raw.children());
            if (!(respawn.get("dimension") instanceof StringTag)) respawn.put("dimension",new StringTag("minecraft:overworld"));
            respawn.put("yaw",new FloatTag(number(respawn.remove("angle")).floatValue()));
            respawn.put("pitch",new FloatTag(0));
            fields.put("respawn",new CompoundTag(respawn));
        }
        var result = new CompoundTag(fields);
        return from < EARLY_END ? (CompoundTag)HistoricalEarlyData.stripItemMarks(result) : result;
    }

    /** Read the inventory as a typed list, then move worn slots before the 4312 schema reads them. */
    public static CompoundTag inventory(CompoundTag root,int from,int to) {
        if (from >= to) return root;
        var fields = new LinkedHashMap<>(root.children());
        if (crosses(from,to,4312)) {
            inventoryLists(fields,from,4312);
            fields = new LinkedHashMap<>(HistoricalEquipmentFix.player(new CompoundTag(fields),from,to).children());
            from = 4312;
        }
        inventoryLists(fields,from,to);
        if (from >= 4312 && to > from && fields.get("equipment") instanceof CompoundTag slots) {
            var worn = new LinkedHashMap<>(slots.children());
            final int readFrom = from;
            for (String slot : SLOTS) field(worn,slot,v -> item(v,readFrom,to));
            fields.put("equipment",new CompoundTag(worn));
        }
        return new CompoundTag(fields);
    }

    public static boolean readsInventory(Tag value) {
        return value instanceof ListTag list
                && ChunkSidecarNbt.elements(list).stream().allMatch(CompoundTag.class::isInstance);
    }

    private static void inventoryLists(Map<String,Tag> fields,int from,int to) {
        if (from >= to) return;
        for (String key : List.of("Inventory","EnderItems"))
            if (readsInventory(fields.get(key))) field(fields,key,v -> mapped(v,e -> item(e,from,to)));
    }

    // Player write-and-read fixes introduce the vehicle and shoulder schemas at 135
    // and 1022. Re-read at each boundary so newly recognized entities and item
    // payloads are interpreted using that schema before subsequent fixes run.
    private static Tag playerEntity(Tag raw,int from,int to,int introduced) {
        int start = Math.max(from,introduced);
        if (from < introduced) raw = rereadEntity(raw,introduced,0);
        if (start < 1022 && to >= 1022) {
            raw = entity(raw,start,1022);
            raw = rereadEntity(raw,1022,0);
            start = 1022;
        }
        return entity(raw,start,to);
    }

    private static Tag rereadEntity(Tag raw,int schema,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag record)) return raw;
        var fields = new LinkedHashMap<>(record.children());
        fields.remove("calcite:unread");
        if (!(fields.get("id") instanceof StringTag id)) return new CompoundTag(fields);
        String kind = schema < 705 ? id.value() : id.value().startsWith(":") ? "minecraft" + id.value()
                : id.value().indexOf(':') < 0 ? "minecraft:" + id.value() : id.value();
        if (!HistoricalFlattenedEntities.known(kind,schema)) return new CompoundTag(fields);
        Tag passengers = fields.remove("Passengers");
        var named = (CompoundTag)HistoricalItemNames.reread(new CompoundTag(fields),schema,false,0);
        fields = new LinkedHashMap<>(named.children());
        if (passengers instanceof ListTag)
            fields.put("Passengers",mapped(passengers,v -> rereadEntity(v,schema,depth + 1)));
        else if (passengers != null) fields.put("Passengers",passengers);
        return new CompoundTag(fields);
    }

    private static Tag entity(Tag raw,int from,int to) {
        if (to <= from) return raw;
        if (from < EARLY_END) {
            raw = HistoricalEarlyData.entity(raw,from,Math.min(EARLY_END,to),0);
            from = EARLY_END;
        }
        return to <= from ? raw : HistoricalEntitySidecarFix.entity(raw,from,to,0);
    }

    private static Tag item(Tag raw,int from,int to) {
        for (int schema : new int[]{135,1022}) if (from < schema && to >= schema) {
            raw = HistoricalEarlyData.rereadPlayerItem(HistoricalEarlyData.item(raw,from,schema),schema,0);
            from = schema;
        }
        if (from < EARLY_END) {
            raw = HistoricalEarlyData.item(raw,from,Math.min(EARLY_END,to));
            from = EARLY_END;
        }
        if (to <= from || !(raw instanceof CompoundTag s)) return raw;
        // The legacy item schema names its embedded entity and block entity when read.
        if (from < 3819)
            s = (CompoundTag)HistoricalItemNames.reread(s,from,false,0);
        return HistoricalComponentItems.selectedStages(s,from,to);
    }

    private static Tag recipes(Tag raw,int from,int to) {
        if (!(raw instanceof CompoundTag book)) return raw;
        var fields = new LinkedHashMap<>(book.children());
        for (String key : List.of("recipes","toBeDisplayed")) {
            if (!(fields.get(key) instanceof ListTag list) || list.elements().stream().anyMatch(v -> !(v instanceof StringTag))) continue;
            fields.put(key,mapped(list,v -> {
                var value = ((StringTag)v).value();
                String name = value.equals("DUMMY") ? value : value.startsWith(":") ? "minecraft" + value
                        : value.indexOf(':') < 0 ? "minecraft:" + value : value;
                for (var step : Recipes.STEPS)
                    if (from * 10 < step.version() && step.version() <= to * 10 && name.equals(step.old())) name = step.next();
                return new StringTag(name);
            }));
        }
        return new CompoundTag(fields);
    }

    private record RecipeRename(int version,String old,String next) {}

    private static final class Recipes {
        static final List<RecipeRename> STEPS = read();
        private static List<RecipeRename> read() {
            try (var stream = HistoricalPlayerMigration.class.getResourceAsStream("/calcite/world/legacy-recipe-renames.tsv")) {
                if (stream == null) throw new IOException("missing historical recipe names");
                try (var lines = new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                    var result = new ArrayList<RecipeRename>();
                    for (String line; (line = lines.readLine()) != null; ) {
                        if (line.startsWith("#") || line.isBlank()) continue;
                        var cols = line.split("\t",-1);
                        result.add(new RecipeRename(Integer.parseInt(cols[0]),cols[1],cols[2]));
                    }
                    return List.copyOf(result);
                }
            } catch (IOException | RuntimeException failure) {
                throw new ExceptionInInitializerError(failure);
            }
        }
    }

    private static Tag position(Map<String,Tag> fields,String x,String y,String z) {
        Number a = ChunkSidecarNbt.number(fields.get(x)), b = ChunkSidecarNbt.number(fields.get(y)), c = ChunkSidecarNbt.number(fields.get(z));
        if (a == null || b == null || c == null) return null;
        fields.remove(x); fields.remove(y); fields.remove(z);
        return new IntArrayTag(new int[]{a.intValue(),b.intValue(),c.intValue()});
    }
    private static void rename(Map<String,Tag> from,Map<String,Tag> to,String key,String name) {
        Tag old = from.remove(key);
        if (old != null) to.put(name,old);
    }
    private static Number number(Tag v) {
        Number n = ChunkSidecarNbt.number(v);
        return n == null ? 0 : n;
    }
    private static boolean crosses(int from,int to,int mark) { return from < mark && to >= mark; }
    private static boolean hasPlayerWrite(int from,int to) {
        for (int key : PLAYER_WRITE_KEYS) if (from * 10 < key && key <= to * 10) return true;
        return false;
    }
    private static void field(Map<String,Tag> fields,String key,UnaryOperator<Tag> fixer) {
        if (fields.containsKey(key)) fields.put(key,fixer.apply(fields.get(key)));
    }
    private static Tag mapped(Tag raw,UnaryOperator<Tag> fixer) {
        if (!(raw instanceof ListTag list)) return raw;
        var values = ChunkSidecarNbt.elements(list);
        var fixed = values.stream().map(fixer).toList();
        return fixed.equals(values) ? raw : ChunkSidecarNbt.mixedList(fixed);
    }
}
