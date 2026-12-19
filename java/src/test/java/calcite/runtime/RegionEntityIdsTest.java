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

public final class RegionEntityIdsTest {
    private static final RegionLayout.Player NEAR = new RegionLayout.Player(1, 0, 0, 0, 4, 0);
    private static final RegionLayout.Player FAR = new RegionLayout.Player(2, 0, 256, 0, 4, 1);
    private static final Placement ONE = new Placement(List.of(NEAR), List.of());
    private static final Placement TWO = new Placement(List.of(NEAR, FAR), List.of());

    private static final class Local implements Contents<Integer> {
        boolean busy;
        String packets, world;
        boolean isEmpty() { return !busy; }
        @Override public List<Handoff<Integer>> strays(long self, RegionLayout.Snapshot ownership) { return List.of(); }
        @Override public void adopt(Integer value, long from) { throw new AssertionError("unexpected migration"); }
    }

    private static int packetDraws(int tick, long actor) {
        if (actor == 2 && tick == 4) return 257;
        if (actor == 2 && tick == 5) return 520;
        return actor == RegionLayout.GLOBAL && (tick == 2 || tick == 3 || tick == 6) ? 0 : 1;
    }

    private static int worldDraws(int tick, long actor) {
        if (tick == 2) return actor == RegionLayout.GLOBAL ? 2 : 3;
        return Math.min(1, packetDraws(tick, actor));
    }

    private static String draw(RegionCounters.IdBlock ids, int count) {
        if (count == 0) {
            eq(ids.onHand(), 0);
            return "-";
        }
        int first = ids.take(), last = first;
        for (int i = 1; i < count; i++) last = ids.take();
        return first + ":" + last + ":" + (ids.last().isPresent() ? ids.last().getAsInt() : "-");
    }

    private static String replay(int workers) {
        var bodies = new ArrayList<Local>();
        var trace = new ArrayList<String>();
        try (var regions = new RegionActors<Local, Integer, Long>(workers, () -> {
            var body = new Local();
            bodies.add(body);
            return body;
        }, Local::isEmpty)) {
            for (int i = 1; i <= 7; i++) {
                int tick = i;
                regions.tick(new Work<Local, Integer, Long>() {
                    @Override public void packets(Actor<Local, Integer, Long> actor) {
                        actor.contents().packets = "packets " + tick + " " + actor.id()
                            + " " + draw(actor.entityIds(), packetDraws(tick, actor.id()));
                    }
                    @Override public void global(List<Escalation<Long>> commands, RegionLayout.Snapshot ownership) {
                        throw new AssertionError("global actor contents were not offered");
                    }
                    @Override public void global(List<Escalation<Long>> commands, RegionLayout.Snapshot ownership, Local global) {
                        if (tick == 2) global.busy = true;
                        for (var local : bodies) {
                            if (local.packets != null) trace.add(local.packets);
                            local.packets = null;
                        }
                    }
                    @Override public void world(Actor<Local, Integer, Long> actor) {
                        actor.contents().world = "world " + tick + " " + actor.id()
                            + " " + draw(actor.entityIds(), worldDraws(tick, actor.id()));
                        if (actor.id() == RegionLayout.GLOBAL) actor.contents().busy = false;
                    }
                    @Override public Placement barrier() {
                        for (var local : bodies) {
                            if (local.world != null) trace.add(local.world);
                            local.world = null;
                        }
                        return switch (tick) {
                            case 1, 2, 5 -> ONE;
                            case 3, 4 -> TWO;
                            default -> Placement.empty();
                        };
                    }
                });
                trace.add("barrier " + tick + " " + regions.layout().regions().size());
            }
        }
        return String.join("\n", trace) + "\n";
    }

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    public static void main(String[] args) throws Exception {
        var one = replay(1);
        eq(one, replay(4));
        try (var fixture = Objects.requireNonNull(RegionEntityIdsTest.class.getResourceAsStream("region-entity-ids-26.4.1.txt"))) {
            eq(one, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(one);
    }
}
