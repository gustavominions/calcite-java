package calcite.wire;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Stock named item components with a fixed (non-registry) network mapping. */
public enum StockAnimalVariant {
    DYE(Bounds.ZERO, Arrays.stream(ScalarItemStacks.DyeColor.values()).map(ScalarItemStacks.DyeColor::saved).toArray(String[]::new)),
    FOX(Bounds.ZERO, "red", "snow"),
    SALMON(Bounds.CLAMP, "small", "medium", "large"),
    PARROT(Bounds.CLAMP, "red_blue", "blue", "green", "yellow_blue", "gray"),
    TROPICAL_FISH(new int[]{0, 256, 512, 768, 1024, 1280, 1, 257, 513, 769, 1025, 1281},
            "kob", "sunstreak", "snooper", "dasher", "brinely", "spotty",
            "flopper", "stripey", "glitter", "blockfish", "betty", "clayfish"),
    MOOSHROOM(Bounds.CLAMP, "red", "brown"),
    RABBIT(new int[]{0, 1, 2, 3, 4, 5, 99}, "brown", "white", "black", "white_splotched", "gold", "salt", "evil"),
    HORSE(Bounds.WRAP, "white", "creamy", "chestnut", "brown", "black", "gray", "dark_brown"),
    LLAMA(Bounds.CLAMP, "creamy", "white", "brown", "gray"),
    AXOLOTL(Bounds.ZERO, "lucy", "wild", "gold", "cyan", "blue");

    private enum Bounds { ZERO, CLAMP, WRAP }
    private final List<String> names;
    private final Bounds bounds;
    private final int[] ids;

    StockAnimalVariant(Bounds bounds, String... names) { this(bounds, null, names); }
    StockAnimalVariant(int[] ids, String... names) { this(Bounds.ZERO, ids, names); }
    StockAnimalVariant(Bounds bounds, int[] ids, String... names) {
        this.names = List.of(names);
        this.bounds = bounds;
        this.ids = ids;
    }

    public record Choice(StockAnimalVariant family, int index) implements ScalarItemStacks.Value {
        public Choice {
            Objects.requireNonNull(family);
            if (index < 0 || index >= family.names.size()) throw new IllegalArgumentException("unknown stock variant");
        }
        public String saved() { return family.names.get(index); }
        int wireId() { return family.ids == null ? index : family.ids[index]; }
    }

    public Choice fromSaved(String name) {
        int index = names.indexOf(name);
        return index < 0 ? null : new Choice(this, index);
    }

    Choice fromWire(int id) {
        if (ids != null) {
            for (int i = 0; i < ids.length; i++) if (ids[i] == id) return new Choice(this, i);
            return new Choice(this, 0);
        }
        int size = names.size();
        int index = id >= 0 && id < size ? id : switch (bounds) {
            case ZERO -> 0;
            case CLAMP -> id < 0 ? 0 : size - 1;
            case WRAP -> Math.floorMod(id, size);
        };
        return new Choice(this, index);
    }
}
