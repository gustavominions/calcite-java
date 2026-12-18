package calcite.game;

import calcite.game.FarmBreeding.Animal;
import calcite.game.FarmBreeding.Kind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

public final class FarmBreedingTest {
    private static final Animal PARENT = animal(1, Kind.COW, 0, true, true, false, 1, 0);

    public static void main(String[] args) throws IOException {
        try (var stream = FarmBreedingTest.class.getResourceAsStream("/calcite/game/farm-breeding-calcite.tsv")) {
            if (stream == null) throw new IOException("missing farm breeding fixture");
            var lines = new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            equal(11, lines.length);
            for (String line : lines) {
                var row = line.split("\t");
                switch (row[0]) {
                    case "selection" -> selection(row);
                    case "ticks" -> distanceAndTime(row);
                    case "offspring" -> offspring(row);
                    default -> throw new AssertionError(line);
                }
            }
            System.out.println("Farm breeding: " + lines.length + " exact Calx checkpoints.");
        }
    }

    private static void selection(String[] row) {
        var farBox = new Animal(10, Kind.COW, new Vec3(1, 0, 0), .85F, new Aabb(25, 0, 0, 26, 1, 1),
                1, true, true, false, 0);
        var near = List.of(PARENT, animal(8, Kind.COW, .1, true, true, true, 1, 0),
                animal(9, Kind.PIG, .1, true, true, false, 1, 0), farBox,
                animal(11, Kind.COW, 1, false, true, false, 1, 0),
                animal(12, Kind.COW, 1, true, false, false, 1, 0),
                animal(13, Kind.COW, 2.01, true, true, false, .1, 0),
                animal(14, Kind.COW, 2, true, true, false, .1, 0),
                animal(15, Kind.COW, -2, true, true, false, 1, 0));
        var goal = new FarmBreeding(1);
        equal(true, goal.canStart(PARENT, near));
        equal(number(row, 1), goal.partner());
        equal(false, goal.continuing(List.of()));
        equal(false, goal.continuing(List.of(animal(14, Kind.COW, 2, true, true, true, 1, 0))));
        var leftLove = animal(14, Kind.COW, 2, true, false, false, 1, 0);
        equal(false, goal.continuing(List.of(leftLove)));
        goal.stop();
        equal(false, goal.canStart(animal(1, Kind.COW, 0, true, false, false, 1, 0), near));
        equal(true, goal.canStart(PARENT, List.of(
                animal(23, Kind.COW, 8.1, true, true, false, 1, 0),
                animal(24, Kind.COW, 8, true, true, false, 1, 0))));
        equal(number(row, 2), goal.partner());
    }

    private static void distanceAndTime(String[] row) {
        var far = animal(9, Kind.COW, 3, true, true, false, 1, 0);
        var close = animal(9, Kind.COW, 2.999, true, true, false, 1, 0);
        var goal = new FarmBreeding(1.25);
        equal(true, goal.canStart(PARENT, List.of(far)));
        var moves = new ArrayList<FarmBreeding.Pursuit>();
        var random = new Random(123);
        equal(null, goal.tick(PARENT, List.of(), 40, moves::add, true, random));
        equal(0, goal.loveTime());
        int birth = 0;
        for (int i = 1; i <= number(row, 2); i++) {
            var other = i < number(row, 1) ? far : close;
            var result = goal.tick(PARENT, List.of(other), 40, moves::add, true, random);
            equal(new FarmBreeding.Pursuit(other.id(), new Vec3(other.feet().x(), .85F, 0),
                    other.feet(), 10, 40, 1.25), moves.getLast());
            if (result != null) {
                birth = i;
                break;
            }
        }
        equal(number(row, 3), birth);
        equal(number(row, 4), goal.loveTime());
        equal(Boolean.parseBoolean(row[5]), goal.continuing(List.of(close)));
        goal.stop();
        equal(null, goal.partner());
        equal(0, goal.loveTime());
    }

    private static void offspring(String[] row) {
        var kind = Kind.values()[number(row, 1)];
        var parent = animal(1, kind, 0, true, true, false, 1, number(row, 3));
        var mate = animal(2, kind, 1, true, true, false, 1, number(row, 4));
        var near = List.of(mate);
        var random = new Random(number(row, 2));
        var goal = new FarmBreeding(1);
        equal(true, goal.canStart(parent, near));
        var movements = new ArrayList<FarmBreeding.Pursuit>();
        for (int i = 1; i < 30; i++)
            equal(null, goal.tick(parent, near, 40, movements::add, Boolean.parseBoolean(row[5]), random));
        var baby = goal.tick(parent, near, 40, movements::add, Boolean.parseBoolean(row[5]), random);
        equal(new FarmBreeding.Birth(mate.id(), kind, parent.feet(), number(row, 6), number(row, 7), 6000), baby);
        equal(30, movements.size());
        equal(number(row, 8), random.nextInt());
    }

    private static Animal animal(int id, Kind kind, double x, boolean alive, boolean love, boolean panicking,
                                 double visibility, int variant) {
        return new Animal(id, kind, new Vec3(x, 0, 0), .85F, new Aabb(x - .45, 0, -.45, x + .45, 1.4, .45),
                visibility, alive, love, panicking, variant);
    }

    private static int number(String[] row, int i) { return Integer.parseInt(row[i]); }
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
