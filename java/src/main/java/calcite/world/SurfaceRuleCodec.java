package calcite.world;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import calcite.wire.NbtCodec.StringTag;

/** JSON codec fields used by written surface rules and conditions. */
final class SurfaceRuleCodec {
    private SurfaceRuleCodec() {}

    static int integer(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof Boolean b) return b ? 1 : 0;
        throw new IllegalArgumentException("expected number");
    }

    static boolean bool(Object value) {
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return (n.intValue() & 255) != 0;
        throw new IllegalArgumentException("expected boolean");
    }

    static double number(Object value) {
        if (value instanceof Boolean b) return b ? 1.0 : 0.0;
        return SurfaceAssets.number(value);
    }

    static float floatRange(Object value, float min, float max) {
        float result=(float)number(value);
        // Codec.floatRange uses Float.compare, including the ordering of signed zero.
        if (Float.compare(result,min)<0 || Float.compare(result,max)>0)
            throw new IllegalArgumentException("number outside surface rule range");
        return result;
    }

    static String type(Map<?,?> fields) {
        return ClimateRouter.qualified(SurfaceAssets.text(fields.get("type")));
    }

    static Set<String> biomes(Object value) {
        if (value == null) throw new IllegalArgumentException("expected biome holder set");
        var names = new HashSet<String>();
        if (value instanceof String s && s.startsWith("#")) {
            names.addAll(ClimateRouter.biomeTag(s.substring(1)));
            return names;
        }
        for (Object item : value instanceof List<?> list ? list : List.of(value)) {
            String name = SurfaceAssets.text(item);
            // A tag is a holder set on its own. Entries of an explicit list must be biome IDs.
            if (name.startsWith("#")) throw new IllegalArgumentException("inline biome tag in list");
            String key = ClimateRouter.qualified(name);
            VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag(key));
            names.add(key);
        }
        return names;
    }

    static Integer anchorPart(Object value) {
        try {
            int n = integer(value);
            return n >= -2032 && n <= 2031 ? n : null;
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }
}
