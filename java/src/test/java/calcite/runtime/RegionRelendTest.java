package calcite.runtime;

import calcite.runtime.RegionActors.Actor;
import calcite.runtime.RegionActors.Contents;
import calcite.runtime.RegionActors.Handoff;
import calcite.runtime.RegionActors.Work;
import calcite.runtime.RegionScheduler.Escalation;
import calcite.runtime.RegionScheduler.Placement;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public final class RegionRelendTest {
    private static final Placement FIXED = new Placement(List.of(new RegionLayout.Player(1, 0, 0, 0, 4, 0)), List.of());

    private static final class Local implements Contents<Integer> {
        boolean busy;
        String packetLine, worldLine;
        boolean isEmpty() { return !busy; }
        @Override public List<Handoff<Integer>> strays(long self, RegionLayout.Snapshot ownership) { return List.of(); }
        @Override public void adopt(Integer value, long from) { throw new AssertionError("unexpected migration"); }
    }

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static String answers(RegionCounters.Drawn maps) {
        return maps.answers().stream().map(a -> a.tag() + ":" + a.value()).collect(Collectors.joining(",", "[", "]"));
    }

    private static String replay(int workers) {
        var bodies = new ArrayList<Local>();
        var trace = new ArrayList<String>();
        try (var regions = new RegionActors<Local, Integer, Long>(workers, () -> {
            var body = new Local();
            bodies.add(body);
            return body;
        }, Local::isEmpty)) {
            regions.tick(new Work<Local, Integer, Long>() {
                @Override public void packets(Actor<Local, Integer, Long> actor) {}
                @Override public void global(List<Escalation<Long>> commands, RegionLayout.Snapshot ownership) {}
                @Override public void world(Actor<Local, Integer, Long> actor) {}
                @Override public Placement barrier() { return FIXED; }
            });
            var fixed = regions.layout();
            eq(bodies.size(), 2);
            for (int i = 1; i <= 4; i++) {
                int tick = i;
                regions.tick(new Work<Local, Integer, Long>() {
                    @Override public void packets(Actor<Local, Integer, Long> actor) {
                        actor.contents().packetLine = "packets " + tick + " " + actor.id() + " " + answers(actor.maps());
                    }

                    @Override public void global(List<Escalation<Long>> commands, RegionLayout.Snapshot ownership) {
                        throw new AssertionError("global actor state was not offered");
                    }

                    @Override public void global(List<Escalation<Long>> commands, RegionLayout.Snapshot ownership, Local global) {
                        eq(commands, List.of());
                        eq(ownership, fixed);
                        for (var body : bodies) trace.add(body.packetLine);
                        if (tick <= 2) global.busy = true;
                        trace.add("global " + tick + " " + global.busy + " " + ownership.regions().size());
                    }

                    @Override public void world(Actor<Local, Integer, Long> actor) {
                        var old = answers(actor.maps());
                        long tag = tick == 1 && actor.id() == 1 ? 555
                                : tick == 2 ? 700 + actor.id()
                                : tick == 3 && actor.id() == 1 ? 900
                                : tick == 4 && actor.id() == 1 ? 901 : -1;
                        String result = "-";
                        if (tag >= 0) {
                            var value = actor.maps().take(tag);
                            result = value.isPresent() ? Integer.toString(value.orElseThrow()) : "queued";
                        }
                        if (actor.id() == RegionLayout.GLOBAL) actor.contents().busy = false;
                        actor.contents().worldLine = "world " + tick + " " + actor.id() + " " + old + " " + tag + " " + result;
                    }

                    @Override public Placement barrier() {
                        for (var body : bodies) trace.add(body.worldLine);
                        return FIXED;
                    }
                });
                if (regions.layout() != fixed) throw new AssertionError("layout unexpectedly changed");
                trace.add("barrier " + tick + " " + fixed.regions().size());
            }
        }
        return String.join("\n", trace) + "\n";
    }

    public static void main(String[] args) throws Exception {
        var one = replay(1);
        var four = replay(4);
        eq(one, four);
        try (var fixture = Objects.requireNonNull(RegionRelendTest.class.getResourceAsStream("region-relend-26.4.1.txt"))) {
            eq(one, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(one);
    }
}
