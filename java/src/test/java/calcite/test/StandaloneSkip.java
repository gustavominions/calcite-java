package calcite.test;

/** The standalone test runner reserves exit 77 for a wholly skipped test. */
public final class StandaloneSkip {
    private StandaloneSkip() {}

    public static void missing(String inputs) {
        System.err.println("missing optional test inputs: " + inputs);
        System.exit(77);
    }
}
