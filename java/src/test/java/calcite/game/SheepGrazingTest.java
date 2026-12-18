package calcite.game;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class SheepGrazingTest {
    private static final BlockPos AT = new BlockPos(-2, 17, 3);
    private static final Vec3 FEET = new Vec3(-1.75, 17, 3.25);

    private static final class Blocks implements SheepGrazing.Terrain {
        final List<BlockPos> queries = new ArrayList<>();
        final boolean plants, grass;

        Blocks(boolean plants, boolean grass) {
            this.plants = plants;
            this.grass = grass;
        }

        @Override public boolean edible(BlockPos block) {
            queries.add(block);
            equal(AT, block);
            return plants;
        }

        @Override public boolean grassBlock(BlockPos block) {
            queries.add(block);
            equal(AT.offset(0, -1, 0), block);
            return grass;
        }
    }

    public static void main(String[] args) throws IOException {
        try (var input = SheepGrazingTest.class.getResourceAsStream("/calcite/game/sheep-grazing-calcite.tsv")) {
            if (input == null) throw new IOException("missing pinned grazing fixture");
            var lines = new String(input.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            equal(9, lines.length);
            for (String line : lines) {
                String[] row = line.split("\t");
                if (row[0].equals("roll")) draws(row);
                else run(row);
            }
            System.out.println("Sheep grazing: " + lines.length + " exact Calx checkpoints.");
        }
    }

    private static void draws(String[] row) {
        var goal = new SheepGrazing();
        var both = new Blocks(true, true);
        equal(false, goal.canStart(AT, both, true, bound -> {
            equal(number(row, 1), bound);
            return 1;
        }));
        equal(List.of(), both.queries);
        equal(true, goal.canStart(AT, both, false, bound -> {
            equal(number(row, 2), bound);
            return 0;
        }));
        equal(List.of(AT), both.queries);
        var below = new Blocks(false, true);
        equal(true, goal.canStart(AT, below, true, bound -> 0));
        equal(List.of(AT, AT.offset(0, -1, 0)), below.queries);
        equal(false, goal.canStart(AT, new Blocks(false, false), false, bound -> 0));
    }

    private static void run(String[] row) {
        var goal = new SheepGrazing();
        boolean locked = flag(row, 3);
        var growth = new AnimalGrowth(AnimalGrowth.Kind.ORDINARY,
                new AnimalGrowth.Saved(number(row, 1), number(row, 2), locked, 0, null, false));
        var terrain = new Blocks(flag(row, 5), flag(row, 4));
        equal(new SheepGrazing.Start(10, true), goal.start());
        equal(20, goal.remaining());
        equal(true, goal.continuing());
        SheepGrazing.Meal ate = null;
        byte wool = -73;
        for (int i = 1; i <= number(row, 7); i++) {
            var update = goal.tick(AT, FEET, terrain, flag(row, 6), wool, growth);
            if (update == null) continue;
            equal(null, ate);
            equal(18, i);
            ate = update;
            wool = update.wool();
        }
        equal(number(row, 8), goal.remaining());
        equal(flag(row, 9), ate != null);
        if (ate != null) {
            equal(AT.offset(0, number(row, 10), 0), ate.food());
            equal(FEET, ate.eatGameEvent());
            equal(SheepGrazing.Change.values()[number(row, 11)], ate.change());
            equal(number(row, 1) < 0 && !locked && number(row, 13) >= 0, ate.reachedAdultAge());
        }
        equal((byte) number(row, 12), wool);
        equal(number(row, 13), growth.saved().age());
        equal(0, growth.forcedAgeTimer());
        goal.stop();
        equal(false, goal.continuing());
        equal(null, goal.tick(AT, FEET, terrain, true, wool, growth));
    }

    private static int number(String[] row, int i) { return Integer.parseInt(row[i]); }
    private static boolean flag(String[] row, int i) { return Boolean.parseBoolean(row[i]); }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
