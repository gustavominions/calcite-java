package calcite.world;

/** Discarding draws must leave the same next bits and preserve a pending Gaussian. */
public final class RandomConsumeTest {
    public static void main(String[] args) {
        int cases = 0;
        for (long seed : new long[]{0, 42, -1, Long.MIN_VALUE, Long.MAX_VALUE, 0x123456789abcdL}) {
            for (int count : new int[]{-5, 0, 1, 4, 5, 17, 50, 262, 1000, 17292, 1000000}) {
                for (int kind = 0; kind < 4; kind++) {
                    var expected = source(kind, seed);
                    var actual = source(kind, seed);
                    expected.nextGaussian();
                    actual.nextGaussian();
                    for (int i = 0; i < count; i++) expected.nextInt();
                    actual.consume(count);
                    if (Double.doubleToLongBits(expected.nextGaussian())
                            != Double.doubleToLongBits(actual.nextGaussian()))
                        throw new AssertionError("discard changed pending Gaussian");
                    for (int i = 0; i < 5; i++)
                        if (expected.nextLong() != actual.nextLong())
                            throw new AssertionError("discard changed stream at " + kind + "/" + count);
                    cases++;
                }
            }
        }

        // The wrapper's extension interface still receives one nextBits(32) call per draw.
        class Custom implements WorldRandomBits {
            int calls;
            public void setSeed(long ignored) {}
            public int nextBits(int bits) {
                if (bits != 32) throw new AssertionError("unexpected width");
                return ++calls;
            }
        }
        var custom = new Custom();
        var wrapper = new WorldgenRandom(custom);
        wrapper.consume(7);
        wrapper.consume(-1);
        if (custom.calls != 7) throw new AssertionError("discard bypassed extension interface");

        // The largest positive count must use the same state as two adjoining skips.
        var maximum = source(0, 42);
        var split = source(0, 42);
        maximum.consume(Integer.MAX_VALUE);
        split.consume(1 << 30);
        split.consume((1 << 30) - 1);
        if (maximum.nextLong() != split.nextLong()) throw new AssertionError("max-count skip");
        System.out.println("Random consume: " + cases + " exact streams plus extension and large-count checks");
    }

    private static WorldgenRandomBits source(int kind, long seed) {
        return switch (kind) {
            case 0 -> new WorldgenRandom.Legacy(seed);
            case 1 -> new WorldgenRandom.Xoroshiro(seed);
            case 2 -> WorldgenRandom.legacy(seed);
            case 3 -> WorldgenRandom.xoroshiro(seed);
            default -> throw new AssertionError();
        };
    }
}
