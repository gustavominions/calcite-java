package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Objects;

/** Passive saved item templates and catalog references. */
public final class StockItemContents {
    private StockItemContents() {}

    public static final int RECIPE_LIMIT = 32;
    private static final Limits RECIPE_WIRE = new Limits(1, RECIPE_LIMIT + 1, 12 << 10, RECIPE_LIMIT);
    private static final Limits LOOT_WIRE = new Limits(1, 3, 1024, 1);

    public record Template(Stack stack) implements ScalarItemStacks.Value {
        public Template { Objects.requireNonNull(stack); }
    }
    public record Projectiles(List<Stack> stacks) implements ScalarItemStacks.Value {
        public static final Projectiles EMPTY = new Projectiles(List.of());
        public Projectiles {
            stacks = List.copyOf(stacks);
            if (stacks.size() > ScalarItemStacks.BUNDLE_ENTRIES)
                throw new IllegalArgumentException("too many stock projectile templates");
        }
    }
    public record Pot(Stack back, Stack left, Stack right, Stack front) implements ScalarItemStacks.Value {
        public static final List<String> SIDES = List.of("back", "left", "right", "front");
        public static boolean stockSherd(String key) {
            return key.equals("minecraft:brick") || key.startsWith("minecraft:") && key.endsWith("_pottery_sherd");
        }
        public Stack side(int i) {
            return switch (i) {
                case 0 -> back;
                case 1 -> left;
                case 2 -> right;
                case 3 -> front;
                default -> throw new IndexOutOfBoundsException(i);
            };
        }
    }

    public record Recipes(List<String> ids) implements ScalarItemStacks.Value {
        public static final Recipes EMPTY = new Recipes(List.of());
        public Recipes {
            ids = List.copyOf(ids);
            if (ids.size() > RECIPE_LIMIT || !ids.stream().allMatch(ScalarItemStacks::stockModelId))
                throw new IllegalArgumentException("invalid stock recipe list");
        }
        public ListTag saved() {
            return new ListTag(ids.isEmpty() ? 0 : 8, ids.stream().map(k -> (Tag)new StringTag(k)).toList());
        }
        static Recipes read(PacketReader r) throws ProtocolException {
            try {
                if (NbtCodec.readNetwork(r, RECIPE_WIRE) instanceof ListTag tag) {
                    var names = new ArrayList<String>(tag.elements().size());
                    for (var value : tag.elements()) {
                        if (!(value instanceof StringTag k)) throw new ProtocolException("invalid stock recipe ID");
                        names.add(k.value());
                    }
                    return new Recipes(names);
                }
            } catch (IOException | IllegalArgumentException invalid) {
                throw new ProtocolException("invalid stock recipe list");
            }
            throw new ProtocolException("stock recipe list requires an NBT list");
        }
        void write(PacketWriter w) throws ProtocolException { nbt(w, saved()); }
    }

    public record Loot(String table, long seed) implements ScalarItemStacks.Value {
        public Loot {
            if (!ScalarItemStacks.stockModelId(table)) throw new IllegalArgumentException("invalid stock loot-table key");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("loot_table", new StringTag(table));
            if (seed != 0) fields.put("seed", new LongTag(seed));
            return new CompoundTag(fields);
        }
        static Loot read(PacketReader r) throws ProtocolException {
            try {
                if (NbtCodec.readNetwork(r, LOOT_WIRE) instanceof CompoundTag tag
                        && tag.children().get("loot_table") instanceof StringTag table) {
                    var seed = tag.children().get("seed");
                    if (seed == null || seed instanceof LongTag)
                        return new Loot(table.value(), seed instanceof LongTag n ? n.value() : 0);
                }
            } catch (IOException | IllegalArgumentException invalid) {
                throw new ProtocolException("invalid stock loot-table reference");
            }
            throw new ProtocolException("stock loot-table reference requires a typed compound");
        }
        void write(PacketWriter w) throws ProtocolException { nbt(w, saved()); }
    }

    private static void nbt(PacketWriter w, Tag saved) throws ProtocolException {
        try { w.raw(NbtCodec.writeNetwork(saved)); }
        catch (IOException invalid) { throw new ProtocolException("cannot write stock item data"); }
    }
}
