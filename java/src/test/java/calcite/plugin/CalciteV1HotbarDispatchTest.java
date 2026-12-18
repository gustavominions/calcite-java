package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static calcite.plugin.CalciteV1HotbarDispatch.*;
import static calcite.plugin.CalciteV1HotbarDispatch.End.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1HotbarDispatchTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final int EVENT = 55;

    public static void main(String[] args) throws Exception {
        var frames = nativeRows("hotbar-event-native", 6);
        var registration = nativeRows("hotbar-registration-native", 6);
        var accepted = register(registration);
        var ran = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(1)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    exercise(turn, frames, accepted);
                    ran.set(true);
                }
                @Override public void world(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(8, 0, -1, 0, 2, 0)), List.of());
                }
            });
        }
        require("owning region ran", true, ran.get());
    }

    private static List<String[]> nativeRows(String name, int rows) throws Exception {
        try (var in = CalciteV1HotbarDispatchTest.class.getResourceAsStream("/calcite/plugin/" + name + ".tsv")) {
            if (in == null) throw new AssertionError(name + " vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            var out = new ArrayList<String[]>();
            for (String line; (line = lines.readLine()) != null;) out.add(line.split("\t"));
            require(name + " rows", rows, out.size());
            return out;
        }
    }

    private static CalciteV1EventRegistration.ActiveBuiltIns register(List<String[]> nativeAbi) {
        var info = CalciteV1Catalog.EVENTS.get(EVENT);
        require("pinned event metadata", List.of(nativeAbi.get(0)), List.of(
                Integer.toString(info.id()), info.name(), Integer.toString(info.scopesMask()),
                Boolean.toString(info.cancellable()), Integer.toString(CalciteV1Catalog.FEATURES.get("core")),
                Integer.toString(info.sinceMinor())));
        for (int i = 0; i < 3; i++) {
            var fields = info.fields().get(i);
            require("pinned event field", List.of(nativeAbi.get(i + 1)),
                    List.of(fields.name(), fields.type(), Boolean.toString(fields.mutable()), Boolean.toString(fields.optional())));
        }
        List<Integer> gates = List.of(checkGate(CalciteV1.Scope.GLOBAL, true, 1, 1),
                checkGate(CalciteV1.Scope.REGION, true, 1, 1), checkGate(CalciteV1.Scope.GLOBAL, false, 1, 1),
                checkGate(CalciteV1.Scope.GLOBAL, true, 1, 0), checkGate(CalciteV1.Scope.GLOBAL, true, 0, 1));
        require("native subscribe gates", List.of(nativeAbi.get(4)).stream().map(Integer::valueOf).toList(), gates);

        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, 12, 0);
        var binding = new CalciteV1EventRegistration.Binding(291, Map.of());
        var result = CalciteV1EventRegistration.lend(new CalciteV1.Invocation(token, 1, 1), "registered", binding, core -> {
            var mem = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            require("observe subscription", gates.getFirst(), core.dispatch(74, token, mem.array(), EVENT, OBSERVE.wire, 0));
            require("early subscription", gates.getFirst(), core.dispatch(74, token, mem.array(), EVENT, EARLY.wire, 8));
            require("native subscription handles", List.of(nativeAbi.get(5)),
                    List.of(Long.toString(mem.getLong(0)), Long.toString(mem.getLong(8))));
            return 0;
        });
        var committed = result.plan().orElseThrow();
        require("committed hotbar mask", Map.of((long) EVENT, 9), committed.eventMasks());
        var failedToken = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, 13, 0);
        var failed = CalciteV1EventRegistration.lend(new CalciteV1.Invocation(failedToken, 1, 1), "failed",
                new CalciteV1EventRegistration.Binding(committed.nextSubscription(), Map.of()), core -> {
                    require("failed load staged subscription", 0,
                            core.dispatch(74, failedToken, new byte[8], EVENT, NORMAL.wire, 0));
                    return -1;
                });
        require("failed load plan", true, failed.plan().isEmpty());
        var active = hooks(List.of(committed), "registered", "failed");
        require("only the committed routes", List.of(
                new CalciteV1EventRegistration.Route("registered", EARLY, 0x1_0000_0037L),
                new CalciteV1EventRegistration.Route("registered", OBSERVE, 0x4_0000_0037L)), active.routes(EVENT));
        return active;
    }

    private static int checkGate(CalciteV1.Scope scope, boolean load, long granted, long features) {
        var token = CalciteV1.ContextToken.make(scope, load, 12, 0);
        return CalciteV1.checkCall(74, token, new CalciteV1.Invocation(token, granted, features));
    }

    private static void exercise(RegionScheduler.Turn<Void> turn, List<String[]> frames,
                                 CalciteV1EventRegistration.ActiveBuiltIns registered) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var dir = directory(turn.actor(), false);
        var always = hooks(List.of(plan("fixture", 2)), "fixture");
        for (var row : frames) {
            int from = Integer.parseInt(row[0]), requested = Integer.parseInt(row[1]);
            var reply = reply(always.routes(EVENT).getFirst(), 1, RETURNED, 0, new ReadInput(),
                    new WriteField("player"), new WriteField("old_slot"), new WriteField("new_slot"), new WriteField("slot"),
                    new ReadCancellation(), new SetCancellation(2), new ReadCancellation());
            var out = replay(turn, world, dir, PLAYER, from, requested, true, always, List.of(reply));
            check(out, Decision.APPLY, requested, OptionalInt.empty(), true, true, true);
            var ops = out.visits().getFirst().observations();
            require("ABI input bytes", row[2], HexFormat.of().formatHex(ops.getFirst().bytes()));
            require("read-only fields and boolean argument", List.of(row[2].length() / 2, -10, -10, -10, -9, 0, -1, 0),
                    results(out.visits().getFirst()));
        }

        var registeredRoutes = registered.routes(EVENT);
        var registeredResult = replay(turn, world, dir, PLAYER, 0, 8, true, registered, List.of(
                reply(registeredRoutes.getLast(), 4, RETURNED, 0, new ReadCancellation()),
                reply(registeredRoutes.getFirst(), 3, RETURNED, 0, new ReadInput(), new SetCancellation(1))));
        check(registeredResult, Decision.KEEP, 0, OptionalInt.of(0), true, false, false);
        require("registered observer reads the early vote", List.of(1), results(registeredResult.visits().getLast()));
        require("registered route receives the native frame", frames.getFirst()[2], HexFormat.of().formatHex(
                registeredResult.visits().getFirst().observations().getFirst().bytes()));

        var active = hooks(List.of(plan("guard", 1), plan("off", 2), plan("peer", 2), plan("tail", 12)),
                "guard", "peer", "tail");
        var routes = active.routes(EVENT);
        require("priorities, active plans and target", List.of(
                new CalciteV1EventRegistration.Route("guard", EARLY, 55),
                new CalciteV1EventRegistration.Route("peer", NORMAL, 55),
                new CalciteV1EventRegistration.Route("tail", LATE, 0x3_0000_0037L),
                new CalciteV1EventRegistration.Route("tail", OBSERVE, 0x4_0000_0037L)), routes);

        var first = reply(routes.get(0), 1, RETURNED, 0, new SetCancellation(1), new ReadCancellation());
        var fail = reply(routes.get(1), 2, RETURNED, -1, new ReadCancellation(), new SetCancellation(0), new ReadCancellation());
        var tail = reply(routes.get(2), 3, RETURNED, 0, new ReadCancellation());
        var observer = reply(routes.get(3), 4, RETURNED, 0, new SetCancellation(0), new ReadCancellation());
        var kept = replay(turn, world, dir, PLAYER, 3, 6, true, active, List.of(observer, tail, fail, first));
        check(kept, Decision.KEEP, 3, OptionalInt.of(3), true, false, false);
        require("staged and discarded uncancel", List.of(1, 0, 0), results(kept.visits().get(1)));
        require("later route sees retained cancel", List.of(1), results(kept.visits().get(2)));
        require("observer cannot undo cancel", List.of(-10, 1), results(kept.visits().getLast()));

        var allow = reply(routes.get(1), 2, RETURNED, 0, new ReadCancellation(), new SetCancellation(0));
        var disabled = reply(routes.get(2), 3, FAULT_DISABLED, 0);
        var changed = replay(turn, world, dir, PLAYER, 3, 6, false, active, List.of(first, allow, disabled, observer));
        check(changed, Decision.APPLY, 6, OptionalInt.empty(), true, true, false);
        require("later route of disabled plugin not visited", 3, changed.visits().size());
        require("disabled plugin", Set.of("tail"), changed.disabledPlugins());

        var skipped = reply(routes.getFirst(), 1, SKIPPED, 0);
        var quiet = reply(routes.get(1), 2, RETURNED, 0, new ReadCancellation());
        var skippedWritable = replay(turn, world, dir, PLAYER, 3, 6, true, active, List.of(skipped, quiet, tail, observer));
        check(skippedWritable, Decision.KEEP, 3, OptionalInt.of(3), true, false, false);
        require("later callback does not see skip veto", List.of(0), results(skippedWritable.visits().get(1)));
        require("writable skip reported", true, skippedWritable.skipped());
        var observerSkip = replay(turn, world, dir, PLAYER, 3, 6, true, active,
                List.of(first, allow, tail, reply(routes.get(3), 4, SKIPPED, 0)));
        check(observerSkip, Decision.APPLY, 6, OptionalInt.empty(), true, true, true);
        require("observer skip reported", true, observerSkip.skipped());

        check(replay(turn, world, dir, PLAYER, 3, 3, true, active, List.of()),
                Decision.UNCHANGED, 3, OptionalInt.empty(), true, false, false);
        check(replay(turn, world, dir, PLAYER, 3, 9, true, active, List.of()),
                Decision.INVALID_SLOT, 3, OptionalInt.empty(), false, false, false);
        check(replay(turn, world, dir, PLAYER, 3, -1, true, active, List.of()),
                Decision.INVALID_SLOT, 3, OptionalInt.empty(), false, false, false);
        check(replay(turn, world, dir, PLAYER, 3, 8, true, hooks(List.of()), List.of()),
                Decision.APPLY, 8, OptionalInt.empty(), true, true, true);
        reject(() -> replay(turn, world, dir, PLAYER, 3, 8, true, active, List.of()));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, 3, 8, true, active, List.of()));
        reject(() -> replay(turn, world, directory(0, false), PLAYER, 3, 8, true, active, List.of()));
        reject(() -> replay(turn, world, dir, PLAYER, 3, 8, true, active, List.of(first, first, tail, observer)));
    }

    private static CalciteV1EventRegistration.ActiveBuiltIns hooks(List<CalciteV1EventRegistration.Plan> plans, String... enabled) {
        return CalciteV1EventRegistration.activeBuiltIns(plans, Set.of(enabled));
    }

    private static CalciteV1EventRegistration.Plan plan(String id, int mask) {
        return new CalciteV1EventRegistration.Plan(id, Map.of((long)EVENT, mask), 1);
    }

    private static Reply reply(CalciteV1EventRegistration.Route route, int serial, End end, int status, Step... steps) {
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, serial, 0);
        return new Reply(route, new CalciteV1.Invocation(token, 0, 1), end, status, List.of(steps));
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor,
                30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }

    private static List<Integer> results(Visit visit) { return visit.observations().stream().map(Observation::status).toList(); }

    private static void check(Outcome out, Decision decision, int slot, OptionalInt correction,
                              boolean activity, boolean epoch, boolean stopUse) {
        require("owner decision", List.of(decision, slot, correction, activity, epoch, stopUse),
                List.of(out.decision(), out.slot(), out.correction(), out.activity(), out.advanceHandEpoch(), out.stopMainHandUse()));
    }

    private static void reject(Runnable task) {
        try { task.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid hotbar loan or transcript accepted");
    }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
