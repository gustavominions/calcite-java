package calcite.wire;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Stock appearances backed by their pinned enum or registry IDs. */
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
    AXOLOTL(Bounds.ZERO, "lucy", "wild", "gold", "cyan", "blue"),
    VILLAGER_VARIANT("villager_type", 0, "desert", "jungle", "plains", "savanna", "snow", "swamp", "taiga"),
    WOLF_VARIANT("wolf_variant", 0, "ashen", "black", "chestnut", "pale", "rusty", "snowy", "spotted", "striped",
            "woods"),
    WOLF_SOUND_VARIANT("wolf_sound_variant", 0, "angry", "big", "classic", "cute", "grumpy", "puglin", "sad"),
    PIG_VARIANT("pig_variant", 0, "cold", "temperate", "warm"),
    PIG_SOUND_VARIANT("pig_sound_variant", 0, "big", "classic", "mini"),
    COW_VARIANT("cow_variant", 0, "cold", "temperate", "warm"),
    COW_SOUND_VARIANT("cow_sound_variant", 0, "classic", "moody"),
    CHICKEN_VARIANT("chicken_variant", 0, "cold", "temperate", "warm"),
    CHICKEN_SOUND_VARIANT("chicken_sound_variant", 0, "classic", "picky"),
    ZOMBIE_NAUTILUS_VARIANT("zombie_nautilus_variant", 0, "temperate", "warm"),
    FROG_VARIANT("frog_variant", 0, "cold", "temperate", "warm"),
    CAT_VARIANT("cat_variant", 0, "all_black", "black", "british_shorthair", "calico", "jellie", "persian",
            "ragdoll", "red", "siamese", "tabby", "white"),
    CAT_SOUND_VARIANT("cat_sound_variant", 0, "classic", "royal"),
    PAINTING_VARIANT("painting_variant", 1, "alban", "aztec", "aztec2", "backyard", "baroque", "bomb", "bouquet",
            "burning_skull", "bust", "cavebird", "changing", "cotan", "courbet", "creebet", "dennis", "donkey_kong",
            "earth", "endboss", "fern", "fighters", "finding", "fire", "graham", "humble", "kebab", "lowmist",
            "match", "meditative", "orb", "owlemons", "passage", "pigscene", "plant", "pointer", "pond", "pool",
            "prairie_ride", "sea", "skeleton", "skull_and_roses", "stage", "sunflowers", "sunset", "tides",
            "unpacked", "void", "wanderer", "wasteland", "water", "wind", "wither"),
    PROVIDES_POTTERY_PATTERN("decorated_pot_pattern", 0, "angler", "archer", "arms_up", "blade", "brewer", "burn",
            "danger", "explorer", "flow", "friend", "guster", "heart", "heartbreak", "howl", "miner", "mourner",
            "plenty", "prize", "scrape", "sheaf", "shelter", "skull", "snort");

    private enum Bounds { ZERO, CLAMP, WRAP }
    private final List<String> names;
    private final Bounds bounds;
    private final int[] ids;
    private final String registry;
    private final int offset;

    StockAnimalVariant(Bounds bounds, String... names) { this(bounds, null, null, 0, names); }
    StockAnimalVariant(int[] ids, String... names) { this(Bounds.ZERO, ids, null, 0, names); }
    StockAnimalVariant(String registry, int offset, String... names) { this(null, null, registry, offset, names); }
    StockAnimalVariant(Bounds bounds, int[] ids, String registry, int offset, String... names) {
        this.names = List.of(names);
        this.bounds = bounds;
        this.ids = ids;
        this.registry = registry;
        this.offset = offset;
    }

    public record Choice(StockAnimalVariant family, int index) implements ScalarItemStacks.Value {
        public Choice {
            Objects.requireNonNull(family);
            if (index < 0 || index >= family.names.size()) throw new IllegalArgumentException("unknown stock variant");
        }
        public String saved() {
            return (family.registry == null ? "" : "minecraft:") + family.names.get(index);
        }
        int wireId() { return family.ids == null ? index + family.offset : family.ids[index]; }
    }

    public Choice fromSaved(String name) {
        if (registry != null && name.startsWith("minecraft:")) name = name.substring(10);
        int index = names.indexOf(name);
        return index < 0 ? null : new Choice(this, index);
    }

    public String registry() { return registry; }

    Choice fromWire(int id) throws ProtocolException {
        return fromWire(id, false);
    }

    Choice fromWire(int id, boolean detached) throws ProtocolException {
        if (registry != null) {
            if (id < offset || id >= offset + names.size()) {
                // a zero holder with an offset is an inline appearance, not a missing registry entry
                if (detached && (offset == 0 || id >= offset)) throw StockItemWireDiagnostic.unknownId(id - offset);
                throw new ProtocolException("unknown or direct stock appearance");
            }
            return new Choice(this, id - offset);
        }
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
