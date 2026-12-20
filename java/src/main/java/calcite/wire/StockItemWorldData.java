package calcite.wire;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached stored world metadata. It does not create, place, load or update world objects. */
public final class StockItemWorldData {
    private StockItemWorldData() {}

    private static final Set<String> ANIMALS = Set.of("minecraft:bee","minecraft:pig","minecraft:cow","minecraft:sheep",
            "minecraft:chicken","minecraft:rabbit","minecraft:salmon","minecraft:cod","minecraft:pufferfish",
            "minecraft:tropical_fish","minecraft:axolotl","minecraft:tadpole");
    private static final Set<String> ANIMAL_NUMBER = Set.of("x","y","z","Health","Age","Variant","IsBaby","HasNectar",
            "HasStung","TicksInHive","CannotEnterHiveTicks","AngerTime");
    private static final Set<String> EMPTY_INVENTORY_BLOCK = Set.of("minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:shulker_box");
    private static final Set<String> SIGN = Set.of("minecraft:sign","minecraft:hanging_sign");

    public record Typed(boolean block, String name, CompoundTag data) implements ScalarItemStacks.Value {
        public Typed {
            if (typeId(block,name) < 0 || !passive(block,name,data))
                throw new IllegalArgumentException("typed stock metadata outside passive subset");
            new StockItemMetadata(data);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>(16);
            data.children().forEach(fields::put);
            fields.put("id",new StringTag(name));
            return new CompoundTag(fields);
        }
        static Typed read(PacketReader r, boolean block) throws ProtocolException {
            int id = r.varInt();
            String name;
            try {
                name = block ? VanillaWorldRegistries.v26_4_1().blockEntityName(id) : StockItemUseData.entityReferenceName(id);
            } catch (IndexOutOfBoundsException invalid) { throw new ProtocolException("unknown stock typed metadata ID"); }
            if (name == null) throw new ProtocolException("unknown stock typed metadata ID");
            var received = StockItemMetadata.read(r).saved();
            var raw = new HashMap<String,Tag>(16);
            received.children().forEach(raw::put);
            raw.remove("id"); // only the decoded registry type supplies the ID
            try { return new Typed(block,name,new CompoundTag(raw)); }
            catch (IllegalArgumentException outside) { throw new ProtocolException("typed stock metadata outside passive subset"); }
        }
        void write(PacketWriter w) throws ProtocolException {
            w.varInt(typeId(block,name));
            new StockItemMetadata(data).write(w);
        }
        public static int typeId(boolean block,String name) {
            return block ? VanillaWorldRegistries.v26_4_1().blockEntityType(name) : StockItemUseData.entityReferenceId(name);
        }
    }

    private static boolean passive(boolean block,String name,CompoundTag root) {
        if (root.children().isEmpty()) return true;
        if (block && EMPTY_INVENTORY_BLOCK.contains(name)) return root.children().entrySet().stream().allMatch(e ->
                e.getKey().equals("Items") && e.getValue() instanceof ListTag list && list.elements().isEmpty()
                        || e.getKey().equals("Lock") && e.getValue() instanceof CompoundTag lock && lock.children().isEmpty());
        if (block && SIGN.contains(name)) return root.children().entrySet().stream().allMatch(e ->
                (e.getKey().equals("front_text") || e.getKey().equals("back_text")) && signSide(e.getValue())
                        || e.getKey().equals("is_waxed") && numeric(e.getValue()));
        if (!block && ANIMALS.contains(name)) return root.children().entrySet().stream().allMatch(e ->
                ANIMAL_NUMBER.contains(e.getKey()) && numeric(e.getValue())
                        || e.getKey().equals("Tags") && e.getValue() instanceof ListTag list && list.elements().stream().allMatch(
                                tag -> tag instanceof StringTag text && ScalarItemStacks.itemLiteralAllowed(text.value())));
        return false;
    }
    private static boolean signSide(Tag tag) {
        return tag instanceof CompoundTag map && map.children().entrySet().stream().allMatch(e -> switch (e.getKey()) {
            case "messages","filtered_messages" -> e.getValue() instanceof ListTag list && list.elements().size() == 4
                    && list.elements().stream().allMatch(x -> {
                        var projected = StockItemLabel.project(BlockSavedText.unwrap(x));
                        return projected != null && projected.error() == null;
                    });
            case "color" -> e.getValue() instanceof StringTag color && ScalarItemStacks.DyeColor.fromSaved(color.value()) != null;
            case "has_glowing_text" -> numeric(e.getValue());
            default -> false;
        });
    }
    private static boolean numeric(Tag tag) { return tag.type() >= 1 && tag.type() <= 6; }

    public record Occupant(Typed entity, int ticks, int minimum) {
        public Occupant {
            if (entity.block() || !entity.name().equals("minecraft:bee")) throw new IllegalArgumentException("not stored stock bee data");
        }
        CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("entity_data",entity.saved());
            fields.put("ticks_in_hive",new IntTag(ticks));
            fields.put("min_ticks_in_hive",new IntTag(minimum));
            return new CompoundTag(fields);
        }
    }

    public record Hive(List<Occupant> occupants) implements ScalarItemStacks.Value {
        public Hive {
            occupants = List.copyOf(occupants);
            if (occupants.isEmpty() || occupants.size() > ScalarItemStacks.HIVE_OCCUPANTS)
                throw new IllegalArgumentException("stock hive outside bounds");
        }
        public ListTag saved() { return new ListTag(10,occupants.stream().map(e -> (Tag)e.saved()).toList()); }
        static ScalarItemStacks.Value read(PacketReader r) throws ProtocolException {
            int count = r.count(ScalarItemStacks.HIVE_OCCUPANTS);
            if (count == 0) return ScalarItemStacks.HiveOccupants.EMPTY;
            try {
                var entries = new ArrayList<Occupant>(count);
                for (int i = 0; i < count; i++) entries.add(new Occupant(Typed.read(r,false),r.varInt(),r.varInt()));
                return new Hive(entries);
            } catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock stored bee data"); }
        }
        void write(PacketWriter w) throws ProtocolException {
            w.varInt(occupants.size());
            for (var bee : occupants) {
                bee.entity().write(w);
                w.varInt(bee.ticks()).varInt(bee.minimum());
            }
        }
    }

    public enum FuelKind {
        COMPOST("layers"), COOKING("burn_time"), BREWING("uses");
        private final String amount;
        FuelKind(String amount) { this.amount = amount; }
        public String amount() { return amount; }
    }
    public record Fuel(FuelKind kind, Tag amount, Tag speed) implements ScalarItemStacks.Value {
        public Fuel {
            if (!resolvable(amount,false) || (kind == FuelKind.COMPOST ? speed != null : !resolvable(speed,true)))
                throw new IllegalArgumentException("invalid passive stock fuel data");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put(kind.amount(),amount);
            if (speed != null) fields.put("speed_multiplier",speed);
            return new CompoundTag(fields);
        }
        static Fuel read(PacketReader r, FuelKind kind) throws ProtocolException {
            try {
                Tag amount = readNumber(r,false);
                return new Fuel(kind,amount,kind == FuelKind.COMPOST ? null : readNumber(r,true));
            } catch (IllegalArgumentException invalid) { throw new ProtocolException("invalid stock fuel data"); }
        }
        void write(PacketWriter w) {
            writeNumber(w,amount);
            if (speed != null) writeNumber(w,speed);
        }
    }
    private static boolean resolvable(Tag value,boolean floating) {
        if (value instanceof StringTag id) return ScalarItemStacks.stockModelId(id.value());
        return floating ? value instanceof FloatTag n && Float.isFinite(n.value()) : value instanceof IntTag;
    }
    private static Tag readNumber(PacketReader r,boolean floating) throws ProtocolException {
        if (!r.bool()) return new StringTag(r.string(256));
        return floating ? new FloatTag(r.f32()) : new IntTag(r.i32());
    }
    private static void writeNumber(PacketWriter w,Tag value) {
        switch (value) {
            case StringTag id -> w.bool(false).string(id.value(),256);
            case FloatTag number -> w.bool(true).f32(number.value());
            case IntTag number -> w.bool(true).i32(number.value());
            default -> throw new IllegalStateException("unknown detached fuel value");
        }
    }

    record Prototype(ScalarItemStacks.Component type, ScalarItemStacks.Value value) {}
    static Map<Integer,List<Prototype>> loadDefaults(int size) throws IOException {
        var staged = new HashMap<Integer,List<Prototype>>();
        try (var data = StockItemWorldData.class.getResourceAsStream("/calcite/wire/stock-item-world-defaults-26.4.1.tsv");
             var input = new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(data), StandardCharsets.US_ASCII))) {
            if (!("R\t26.4.1\t" + size).equals(input.readLine())) throw new IOException("wrong world data defaults profile");
            for (String row; (row = input.readLine()) != null;) {
                var f = row.split("\t",-1);
                int id = Integer.parseInt(f[1]);
                if (id < 0 || id >= size) throw new IOException("bad world data default item");
                Prototype next;
                if (f[0].equals("ENTITY") && f.length == 3)
                    next = new Prototype(ScalarItemStacks.Component.ENTITY_DATA,new Typed(false,f[2],new CompoundTag(Map.of())));
                else if (f.length == 4) {
                    var kind = FuelKind.valueOf(f[0]);
                    var type = switch (kind) {
                        case COMPOST -> ScalarItemStacks.Component.COMPOSTABLE;
                        case COOKING -> ScalarItemStacks.Component.COOKING_FUEL;
                        case BREWING -> ScalarItemStacks.Component.BREWING_FUEL;
                    };
                    next = new Prototype(type,new Fuel(kind,fixtureNumber(f[2],false),kind == FuelKind.COMPOST ? null : fixtureNumber(f[3],true)));
                } else throw new IOException("bad world data default row");
                var values = staged.computeIfAbsent(id, ignored -> new ArrayList<>());
                if (values.stream().anyMatch(e -> e.type() == next.type())) throw new IOException("duplicate stock world-data default");
                values.add(next);
            }
        }
        staged.replaceAll((id,values) -> List.copyOf(values));
        return Map.copyOf(staged);
    }

    private static Tag fixtureNumber(String value,boolean floating) {
        if (value.contains(":")) return new StringTag(value);
        return floating ? new FloatTag(Float.parseFloat(value)) : new IntTag(Integer.parseInt(value));
    }
}
