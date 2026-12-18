package calcite.plugin;

import java.util.Map;

import static calcite.wire.NbtCodec.*;

/** The pinned owner comparison, not byte or whole-stack NBT equality. */
final class CalciteV1HeldStack {
    private enum Mode { RAW, PATCH, TEXT }

    private static final CompoundTag EMPTY_PATCH = new CompoundTag(Map.of());
    private static final String AIR = "minecraft:air";

    private CalciteV1HeldStack() {}

    static boolean matches(CompoundTag before, CompoundTag after) {
        return count(before) == count(after) && item(before).equals(item(after))
                && same(patch(before), patch(after), Mode.PATCH);
    }

    private static int count(CompoundTag stack) {
        if (stack == null) return 0;
        return stack.children().get("count") instanceof IntTag count ? count.value() : 1;
    }

    private static String item(CompoundTag stack) {
        return stack != null && stack.children().get("id") instanceof StringTag id ? id.value() : AIR;
    }

    private static Tag patch(CompoundTag stack) {
        return stack == null ? EMPTY_PATCH : stack.children().getOrDefault("components", EMPTY_PATCH);
    }

    private static boolean same(Tag a, Tag b, Mode mode) {
        return switch (a) {
            case CompoundTag x -> b instanceof CompoundTag y && matchingFields(x, y, mode);
            case ListTag x -> b instanceof ListTag y && matchingElements(x, y, mode == Mode.TEXT ? Mode.TEXT : Mode.RAW);
            case FloatTag x -> b instanceof FloatTag y && Float.floatToRawIntBits(x.value()) == Float.floatToRawIntBits(y.value());
            case DoubleTag x -> b instanceof DoubleTag y && Double.doubleToRawLongBits(x.value()) == Double.doubleToRawLongBits(y.value());
            default -> a.equals(b);
        };
    }

    private static boolean matchingFields(CompoundTag a, CompoundTag b, Mode mode) {
        if (a.children().size() != b.children().size()) return false;
        for (var entry : a.children().entrySet()) {
            String key = entry.getKey();
            Tag x = entry.getValue(), y = b.children().get(key);
            if (y == null) return false;
            if (mode == Mode.RAW || rawField(key)) {
                if (!same(x, y, Mode.RAW)) return false;
            } else if (mode == Mode.PATCH) {
                if (!same(x, y, Mode.TEXT)) return false;
            } else if (key.equals("components")) {
                if (!same(x, y, Mode.PATCH)) return false;
            } else if (key.equals("color")) {
                if (!sameColor(x, y)) return false;
            } else if (!same(x, y, Mode.TEXT)) return false;
        }
        return true;
    }

    private static boolean matchingElements(ListTag a, ListTag b, Mode mode) {
        if (a.elements().size() != b.elements().size()) return false;
        for (int i = 0; i < a.elements().size(); i++)
            if (!same(a.elements().get(i), b.elements().get(i), mode)) return false;
        return true;
    }

    private static boolean rawField(String key) {
        if (key.startsWith("minecraft:")) key = key.substring(10);
        return switch (key) {
            case "custom_data", "entity_data", "bucket_entity_data", "block_entity_data" -> true;
            default -> false;
        };
    }

    private static boolean sameColor(Tag a, Tag b) {
        if (a instanceof StringTag x && b instanceof StringTag y) {
            int left = rgb(x.value()), right = rgb(y.value());
            if (left >= 0 && right >= 0) return left == right;
        }
        return same(a, b, Mode.RAW);
    }

    private static int rgb(String value) {
        if (value.startsWith("#")) {
            try {
                int parsed = Integer.parseInt(value, 1, value.length(), 16);
                return parsed >= 0 && parsed <= 0xffffff ? parsed : -1;
            } catch (NumberFormatException invalid) {
                return -1;
            }
        }
        return switch (value) {
            case "black" -> 0x000000;
            case "dark_blue" -> 0x0000aa;
            case "dark_green" -> 0x00aa00;
            case "dark_aqua" -> 0x00aaaa;
            case "dark_red" -> 0xaa0000;
            case "dark_purple" -> 0xaa00aa;
            case "gold" -> 0xffaa00;
            case "gray" -> 0xaaaaaa;
            case "dark_gray" -> 0x555555;
            case "blue" -> 0x5555ff;
            case "green" -> 0x55ff55;
            case "aqua" -> 0x55ffff;
            case "red" -> 0xff5555;
            case "light_purple" -> 0xff55ff;
            case "yellow" -> 0xffff55;
            case "white" -> 0xffffff;
            default -> -1;
        };
    }
}
