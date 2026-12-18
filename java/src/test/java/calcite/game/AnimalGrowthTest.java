package calcite.game;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

public final class AnimalGrowthTest {
    private static final Vec3 FEET = new Vec3(.25, 1, 2);
    private static final UUID PLAYER = new UUID(7, 8);

    public static void main(String[] args) throws IOException {
        var lines = new ArrayList<String>();
        var calf = of(AnimalGrowth.Kind.ORDINARY, -24000, false, 0, false);
        var calfRandom = new Random(148);
        equal(AnimalGrowth.Feeding.FED_BABY, calf.feed(true, true, true, PLAYER));
        lines.add(row("fed", calf));
        add(lines, tick(calf, calfRandom));
        lines.add(row("fed-tick", calf));
        equal(AnimalGrowth.Lock.PASS, calf.useGoldenDandelion(true, true));
        equal(AnimalGrowth.Lock.LOCKED, calf.useGoldenDandelion(true, false));
        equal(AnimalGrowth.Lock.PASS, calf.useGoldenDandelion(true, false));
        equal(AnimalGrowth.Feeding.PASS, calf.feed(true, true, true, PLAYER));
        lines.add(row("locked", calf));
        add(lines, tick(calf, calfRandom));
        lines.add(row("locked-tick", calf));

        var sniffer = of(AnimalGrowth.Kind.SNIFFER, -193, true, 0, true);
        equal(AnimalGrowth.Lock.UNLOCKED, sniffer.useGoldenDandelion(true, false));
        lines.add(row("unlocked", sniffer));
        add(lines, tick(sniffer, new Random(149)));
        lines.add(row("unlocked-tick", sniffer));

        var adult = of(AnimalGrowth.Kind.ORDINARY, 0, false, 0, false);
        equal(AnimalGrowth.Feeding.PASS, adult.feed(false, true, true, PLAYER));
        equal(AnimalGrowth.Feeding.PASS, adult.feed(true, false, true, PLAYER));
        equal(AnimalGrowth.Feeding.PASS, adult.feed(true, true, false, PLAYER));
        equal(AnimalGrowth.Feeding.STARTED_LOVE, adult.feed(true, true, true, PLAYER));
        equal(AnimalGrowth.Feeding.PASS, adult.feed(true, true, true, new UUID(0, 0)));
        equal(PLAYER, adult.saved().loveCause());
        var adultRandom = new Random(150);
        for (int i = 0; i < 10; i++) add(lines, tick(adult, adultRandom));
        lines.add(row("love-tick", adult));
        lines.add("random\t" + adultRandom.nextInt());
        adult.finishBreeding();
        add(lines, tick(adult, adultRandom));
        lines.add(row("cooldown", adult));
        equal(AnimalGrowth.Feeding.PASS, adult.feed(true, true, true, PLAYER));

        var baby = of(AnimalGrowth.Kind.ORDINARY, -1, false, 53, false);
        equal(false, baby.tick(false, FEET, .9F, 1.4F, new Random(151)).becameAdult());
        equal(-1, baby.saved().age());
        baby = of(AnimalGrowth.Kind.ORDINARY, -1, false, 53, false);
        equal(true, tick(baby, new Random(151)).becameAdult());
        lines.add(row("grew", baby));

        try (var stream = AnimalGrowthTest.class.getResourceAsStream("/calcite/game/animal-growth-calcite.tsv")) {
            if (stream == null) throw new IOException("missing pinned animal growth fixture");
            equal(new String(stream.readAllBytes(), StandardCharsets.UTF_8), String.join("\n", lines) + "\n");
        }
        System.out.println("Animal growth: " + lines.size() + " exact Calx checkpoints.");
    }

    private static AnimalGrowth of(AnimalGrowth.Kind kind, int age, boolean locked, int love, boolean persistent) {
        return new AnimalGrowth(kind, new AnimalGrowth.Saved(age, 0, locked, love, null, persistent));
    }

    private static AnimalGrowth.Tick tick(AnimalGrowth animal, Random random) {
        return animal.tick(true, FEET, .9F, 1.4F, random);
    }

    private static String row(String label, AnimalGrowth animal) {
        var state = animal.saved();
        return String.join("\t", label, Integer.toString(state.age()), Integer.toString(state.forcedAge()),
                Integer.toString(animal.forcedAgeTimer()), Integer.toString(state.inLove()),
                Boolean.toString(state.locked()), Integer.toString(animal.lockParticleTicks()), Boolean.toString(state.persistent()));
    }

    private static void add(ArrayList<String> lines, AnimalGrowth.Tick tick) {
        for (var p : tick.particles()) {
            String effect = switch (p.effect()) {
                case HAPPY_VILLAGER -> "happy";
                case PAUSE_MOB_GROWTH -> "pause";
                case RESET_MOB_GROWTH -> "reset";
            };
            lines.add(String.join("\t", "particle", effect, bits(p.at().x()), bits(p.at().y()), bits(p.at().z())));
        }
    }

    private static String bits(double value) {
        return Long.toUnsignedString(Double.doubleToRawLongBits(value));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
