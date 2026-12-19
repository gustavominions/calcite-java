package calcite.plugin;

import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput;
import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import com.dylibso.chicory.runtime.ByteArrayMemory;
import com.dylibso.chicory.runtime.HostFunction;
import com.dylibso.chicory.runtime.ImportValues;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.wasm.Parser;
import com.dylibso.chicory.wasm.types.FunctionType;
import com.dylibso.chicory.wasm.types.MemoryLimits;
import com.dylibso.chicory.wasm.types.ValType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Exact authored guest only; never used by the default endpoint, TCP listener or server. */
public final class ChicoryHotbarFixture {
    private static final HexFormat HEX = HexFormat.of();
    private static final long PLAYER = 0x0100_0003_0000_0008L;
    private static final CalciteV1ChunkView.World WORLD = new CalciteV1ChunkView.World(0x0300_0001_0000_0000L,
            "minecraft:overworld", 0);
    private static final int EVENT = 55, FRAME_SIZE = 49, HANDLE_AT = 80;
    private static final String PLUGIN = "slot-fixture";
    private static final List<String> ONLY = List.of("event_subscribe", "invocation_input", "event_cancel");

    private ChicoryHotbarFixture() {}

    public static void run() throws Exception {
        byte[] module = HEX.parseHex(Files.readString(Path.of("fixtures/hotbar-guest.hex")).replaceAll("\\s", ""));
        equal("9eb3ee074e54c724e4843514c5de16b94e12c2f9599dba3c544f578fec0994cd",
                HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(module)));
        var nativeFrames = Files.readAllLines(Path.of("../../src/test/resources/calcite/plugin/hotbar-event-native.tsv"));
        var exercised = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(1)) {
            var work = new RegionScheduler.Work<Void>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    exercise(turn, new Guest(module), nativeFrames);
                    exercised.set(true);
                }
                @Override public void world(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered,
                                             RegionLayout.Snapshot snapshot) {}
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(8, 0, -1, 0, 2, 0)), List.of());
                }
            };
            scheduler.tick(work);
            scheduler.tick(work);
        }
        equal(true, exercised.get());
        System.out.println("Chicory hotbar fixture: pinned ABI guest reached the selected-slot owner");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn, Guest guest, List<String> reference) {
        var load = token(CalciteV1.Scope.GLOBAL, true, 1);
        var plan = CalciteV1EventRegistration.lend(invocation(load), PLUGIN,
                new CalciteV1EventRegistration.Binding(1, Map.of()),
                core -> guest.invoke("calcite_v1_on_load", core, load, load.raw())).plan().orElseThrow();
        equal(Map.of(55L, 2), plan.eventMasks());
        var hooks = CalciteV1EventRegistration.activeBuiltIns(List.of(plan), Set.of(PLUGIN));
        var dir = directory(turn.actor());
        var owner = new SlotOwner(turn, dir, hooks, guest);
        var input = new PlayerHeldInput<>(owner);

        equal(PlayerHeldInput.Selection.INVALID, input.select(9));
        equal(PlayerHeldInput.Selection.SAME, input.select(0));
        equal(List.of("warn:9", "select:0", "acted"), owner.trace);
        equal(0, owner.calls);
        owner.trace.clear();

        var region = invocation(token(CalciteV1.Scope.REGION, false, 2));
        reject(() -> CalciteV1HotbarDispatch.cancelSelection(turn, WORLD, dir, PLAYER, 0, 8, hooks,
                invocation(load), guest::event));
        reject(() -> CalciteV1HotbarDispatch.cancelSelection(turn, WORLD, directory(0), PLAYER, 0, 8, hooks,
                region, guest::event));
        equal(0, guest.eventCalls);

        equal(PlayerHeldInput.Selection.CANCELLED, input.select(8));
        equal(0, owner.selected);
        equal(List.of("event:0:8", "correct:0", "acted"), owner.trace);

        owner.trace.clear();
        owner.selected = 4;
        equal(PlayerHeldInput.Selection.CHANGED, input.select(7));
        equal(7, owner.selected);
        equal(List.of("event:4:7", "epoch", "stop", "select:7", "acted"), owner.trace);

        owner.trace.clear();
        owner.selected = 1;
        equal(PlayerHeldInput.Selection.CHANGED, input.select(5));
        equal(5, owner.selected);
        equal(List.of("event:1:5", "epoch", "stop", "select:5", "acted"), owner.trace);
        equal(3, owner.calls);
        equal(List.of(0, 0, -1), guest.statuses);
        equal(List.of("0:8", "1:5"), guest.stagedVetoes);
        equal(List.of(reference.get(0), reference.get(2), reference.get(5)), guest.frames);
    }

    private static final class Guest {
        private final Thread owner = Thread.currentThread();
        private final byte[] transfer = new byte[HANDLE_AT + Long.BYTES];
        private final Instance instance;
        private CalciteV1Core active;
        private CalciteV1.ContextToken context;
        private int eventCalls;
        private final ArrayList<Integer> statuses = new ArrayList<>();
        private final ArrayList<String> stagedVetoes = new ArrayList<>(), frames = new ArrayList<>();

        Guest(byte[] module) {
            var names = new ArrayList<String>();
            for (var item : ((CalciteV1WasmImports.Complete) CalciteV1WasmImports.scan(module)).imports()) {
                equal("calcite_v1", item.module());
                equal(CalciteV1WasmImports.Kind.FUNCTION, item.kind());
                names.add(item.name());
            }
            equal(ONLY, names);
            var imports = ImportValues.builder();
            for (String name : ONLY) {
                var entry = CalciteV1WasmImportContract.byName("calcite_v1", name).orElseThrow();
                var params = new ArrayList<ValType>();
                for (char type : entry.signature().parameters().toCharArray())
                    params.add(type == 'I' ? ValType.I64 : ValType.I32);
                imports.addFunction(new HostFunction("calcite_v1", name, FunctionType.of(params, List.of(ValType.I32)),
                        (caller, args) -> new long[]{imported(caller, entry.id(), args)}));
            }
            instance = Instance.builder(Parser.parse(module)).withStart(false).withMemoryFactory(ByteArrayMemory::new)
                    .withMemoryLimits(new MemoryLimits(1, 1)).withImportValues(imports.build()).build();
            equal(1, instance.memory().pages());
            equal(1, instance.memory().maximumPages());
            equal(65_537L, instance.export("calcite_v1_plugin_abi").apply()[0]);
        }

        private int imported(Instance caller, int id, long[] args) {
            if (Thread.currentThread() != owner || active == null || caller != instance || args[0] != context.raw())
                return CalciteV1.STALE_CONTEXT;
            if (id == 74 && context.inLoad() && context.scope() == CalciteV1.Scope.GLOBAL.code()) {
                equal(List.of(55L, 1L, (long) HANDLE_AT), List.of(args[1], args[2], args[3]));
                int status = active.dispatch(74, context, transfer, args[1], args[2], args[3]);
                if (status >= 0) caller.memory().write(HANDLE_AT, transfer, HANDLE_AT, Long.BYTES);
                return status;
            }
            if (context.inLoad() || context.scope() != CalciteV1.Scope.REGION.code()) return CalciteV1.WRONG_SCOPE;
            if (id == 6) {
                equal(List.of(0L, (long) FRAME_SIZE), List.of(args[1], args[2]));
                int status = active.dispatch(6, context, transfer, args[1], args[2]);
                if (status == FRAME_SIZE) caller.memory().write(0, transfer, 0, status);
                return status;
            }
            equal(75, id);
            equal(1L, args[1]);
            int status = active.dispatch(75, context, transfer, args[1]);
            if (status == CalciteV1.OK) stagedVetoes.add(transfer[30] + ":" + transfer[15]);
            return status;
        }

        int event(CalciteV1Core core, CalciteV1.ContextToken token, long target, int length) {
            eventCalls++;
            int status = invoke("calcite_v1_on_call", core, token, token.raw(), 0, target, length);
            byte[] frame = instance.memory().readBytes(0, FRAME_SIZE);
            frames.add(frame[30] + "\t" + frame[15] + "\t" + HEX.formatHex(frame));
            statuses.add(status);
            return status;
        }

        int invoke(String export, CalciteV1Core core, CalciteV1.ContextToken token, long... args) {
            equal(owner, Thread.currentThread());
            equal(null, active);
            active = core;
            context = token;
            try {
                return (int) instance.export(export).apply(args)[0];
            } finally {
                active = null;
                context = null;
            }
        }
    }

    private static final class SlotOwner implements PlayerHeldInput.World<Void> {
        private final RegionScheduler.Turn<Void> turn;
        private final CalciteV1PlayerView directory;
        private final CalciteV1EventRegistration.ActiveBuiltIns hooks;
        private final Guest guest;
        private final ArrayList<String> trace = new ArrayList<>();
        private int selected, calls;

        SlotOwner(RegionScheduler.Turn<Void> turn, CalciteV1PlayerView directory,
                  CalciteV1EventRegistration.ActiveBuiltIns hooks, Guest guest) {
            this.turn = turn;
            this.directory = directory;
            this.hooks = hooks;
            this.guest = guest;
        }

        @Override public int selectedSlot() { return selected; }
        @Override public void selectSlot(int slot) { trace.add("select:" + slot); selected = slot; }
        @Override public void advanceHandEpoch() { trace.add("epoch"); }
        @Override public Hand usedItemHand() { return Hand.MAIN; }
        @Override public void stopUsing() { trace.add("stop"); }
        @Override public void acted() { trace.add("acted"); }
        @Override public void sendHeldSlot(int slot) { trace.add("correct:" + slot); }
        @Override public void warnInvalidSlot(int slot) { trace.add("warn:" + slot); }
        @Override public boolean listensForSlotChange() { return hooks.contains(EVENT); }
        @Override public boolean cancelSlotChange(int oldSlot, int newSlot) {
            equal(selected, oldSlot);
            trace.add("event:" + oldSlot + ":" + newSlot);
            var context = invocation(token(CalciteV1.Scope.REGION, false, ++calls + 2));
            return CalciteV1HotbarDispatch.cancelSelection(turn, WORLD, directory, PLAYER, oldSlot, newSlot,
                    hooks, context, guest::event);
        }
        @Override public boolean clientLoaded() { return true; }
        @Override public void rememberInput(int rawFlags) {}
        @Override public boolean sneaking() { return false; }
        @Override public void setSneaking(boolean crouching) {}
        @Override public void resetAttackStrength() {}
        @Override public int entityId() { return 8; }
        @Override public Void markedHeld(Hand hand) { return null; }
        @Override public NbtCodec.Tag animationComponent(Hand hand, String key) { return null; }
        @Override public void sendSwing(int entity, Hand hand, PlayerHeldInput.Animation animation, boolean selfAlso) {}
    }

    private static CalciteV1PlayerView directory(long actor) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "fixture", new UUID(1, 2)),
                WORLD.handle(), -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor,
                30, -10, "", false);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, null, null, null);
    }

    private static CalciteV1.ContextToken token(CalciteV1.Scope scope, boolean load, int serial) {
        return CalciteV1.ContextToken.make(scope, load, serial, 0);
    }

    private static CalciteV1.Invocation invocation(CalciteV1.ContextToken token) {
        return new CalciteV1.Invocation(token, 1, 1);
    }

    private static void reject(Runnable invoke) {
        try { invoke.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid owner or scope entered guest");
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
