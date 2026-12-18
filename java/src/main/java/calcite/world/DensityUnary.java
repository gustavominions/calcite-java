package calcite.world;

/** Stock density transforms, with the original sample and interval operations. */
enum DensityUnary {
    ABS, SQUARE, CUBE, SQRT, HALF_NEGATIVE, QUARTER_NEGATIVE, RECIPROCAL, NEGATE, SQUEEZE, LOG, SIGN;

    static DensityUnary named(String kind) {
        return switch (kind) {
            case "abs" -> ABS;
            case "square" -> SQUARE;
            case "cube" -> CUBE;
            case "sqrt" -> SQRT;
            case "half_negative" -> HALF_NEGATIVE;
            case "quarter_negative" -> QUARTER_NEGATIVE;
            case "reciprocal" -> RECIPROCAL;
            case "negate" -> NEGATE;
            case "squeeze" -> SQUEEZE;
            case "log" -> LOG;
            case "sign" -> SIGN;
            default -> throw new IllegalArgumentException("unknown unary density transform");
        };
    }

    float sample(float x) {
        return switch (this) {
            case ABS -> Math.abs(x);
            case SQUARE -> x * x;
            case CUBE -> x * x * x;
            case SQRT -> (float)Math.sqrt(x);
            case HALF_NEGATIVE -> x > 0f ? x : x * 0.5f;
            case QUARTER_NEGATIVE -> x > 0f ? x : x * 0.25f;
            case RECIPROCAL -> 1f / x;
            case NEGATE -> -x;
            case SQUEEZE -> {
                float c = Math.clamp(x, -1f, 1f);
                yield c / 2f - c * c * c / 24f;
            }
            case LOG -> (float)StrictMath.log(x);
            case SIGN -> Math.signum(x);
        };
    }

    // A null range is the stock NaI, not an unbounded interval.
    TerrainNoise.Range range(TerrainNoise.Range input) {
        if (input == null) return null;
        float lo = input.min(), hi = input.max();
        boolean hasZero = lo <= 0f && hi >= 0f;
        return switch (this) {
            case ABS, SQUARE -> {
                float a = sample(lo), b = sample(hi);
                yield bounds(hasZero ? 0f : Math.min(a, b), Math.max(a, b));
            }
            case SQRT -> sqrtRange(lo, hi, hasZero);
            case RECIPROCAL -> {
                if (lo == 0f && hi == 0f) yield null;
                if (!hasZero) yield bounds(1f / hi, 1f / lo);
                yield bounds(lo == 0f ? 1f / hi : Float.NEGATIVE_INFINITY,
                        hi == 0f ? 1f / lo : Float.POSITIVE_INFINITY);
            }
            case NEGATE -> bounds(0f - hi, 0f - lo);
            case LOG -> hi < 0f ? null : bounds(sample(Math.max(lo, 0f)), sample(Math.max(hi, 0f)));
            case SIGN -> lo == hi ? bounds(sample(lo), sample(lo))
                    : hasZero ? bounds(lo == 0f ? 0f : -1f, hi == 0f ? 0f : 1f)
                    : bounds(sample(lo), sample(hi));
            default -> bounds(sample(lo), sample(hi));
        };
    }

    private static TerrainNoise.Range sqrtRange(float lo, float hi, boolean hasZero) {
        // The interval uses pow(0.5), which differs from sampled sqrt at -0 and -infinity.
        float a = (float)StrictMath.pow(lo, 0.5), b = (float)StrictMath.pow(hi, 0.5);
        if (Float.isNaN(a)) a = b;
        if (Float.isNaN(b)) b = a;
        if (Float.isNaN(a)) return null;
        return bounds(hasZero ? 0f : Math.min(a, b), Math.max(a, b));
    }

    static TerrainNoise.Range bounds(float lo, float hi) {
        // Interval.of canonicalizes the signed lower zero for [0, 1].
        return new TerrainNoise.Range(hi == 1f && lo == 0f ? 0f : lo, hi);
    }
}
