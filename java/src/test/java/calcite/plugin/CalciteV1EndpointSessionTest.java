package calcite.plugin;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CalciteV1EndpointSessionTest {
    private static final long TARGETS = 0x0800_0001_0000_0000L;
    private static final byte[] NONE = new byte[0], ABI = {1, 0, 1, 0}, TARGET_SLICE = {0, 1, 0};
    private static final CalciteV1EventRegistration.Binding REGISTRATION =
            new CalciteV1EventRegistration.Binding(291, Map.of());

    public static void main(String[] args) throws InterruptedException {
        scratchContract();
        rejectedLoad();
        absentUnloadAndClose();
        throwingAndReentry();
        managedCallClock();
    }

    private static void managedCallClock(){
        var starts=new java.util.ArrayList<Long>();
        var cores=new java.util.ArrayList<CalciteV1Core>();
        CalciteV1EndpointSession.Hook hook=(call,core)->{
            long start=core.managedCallStartNanos();
            if(System.nanoTime()-start<0)throw new AssertionError("managed start after callback");
            reject(()->core.bindManagedCallStart(System.nanoTime()));
            starts.add(start);cores.add(core);
            return 0;
        };
        try(var fixture=session(hook,hook,Optional.of(hook))){
            eq("clock load",0,fixture.load().status());
            eq("clock first call",0,fixture.call(0,0,NONE).status());
            eq("clock second call",0,fixture.call(0,0,NONE).status());
            eq("clock unload",0,fixture.unload().status());
        }
        eq("clock phases",4,starts.size());
        for(int i=1;i<starts.size();i++)if(starts.get(i)-starts.get(i-1)<0)
            throw new AssertionError("nonmonotonic owner starts");
        for(var core:cores)reject(core::managedCallStartNanos);
    }

    private static void scratchContract() {
        var keptCore = new CalciteV1Core[1];
        var keptToken = new CalciteV1.ContextToken[1];
        var phases = new java.util.ArrayList<CalciteV1EndpointSession.Phase>();
        try (var fixture = session((call, core) -> {
            phases.add(call.phase());
            if (!call.token().inLoad()) throw new AssertionError("load token missing phase flag");
            byte[] memory = new byte[64];
            // Mirror the fixed scratch-target fixture's actual imports without executing a module.
            eq("ABI version", 0, core.dispatch(0, call.token(), memory, 20));
            eq("freeze target output", 0, core.dispatch(7, call.token(), memory, 20, 4));
            eq("load-only registration", 0, core.dispatch(74, call.token(), memory, 55, 1, 0));
            keptCore[0] = core;
            keptToken[0] = call.token();
            return 7;
        }, (call, core) -> {
            phases.add(call.phase());
            eq("ordinary call scope", false, call.token().inLoad());
            eq("fixture target", TARGETS, call.target());
            eq("target ABI input length", 0, call.inputLength());
            byte[] memory = new byte[64];
            eq("callback can't register", CalciteV1.WRONG_PHASE, core.dispatch(74, call.token(), memory, 55, 0, 0));
            if (call.kind() == 2) return 0;
            eq("keep target slice on undersized read", 3,
                    core.dispatch(8, call.token(), memory, call.target(), 1, 0xffff_ffffL, 0xffff_ffffL, 0));
            eq("retry target slice", 3, core.dispatch(135, call.token(), memory, 31, 16));
            eq("call output", 0, core.dispatch(7, call.token(), memory, 31, 3));
            return call.kind() == 1 ? -10 : 0;
        }, Optional.of((call, core) -> {
            phases.add(call.phase());
            return core.dispatch(9, call.token(), NONE, TARGETS);
        }))) {
            reject(() -> fixture.call(0, TARGETS, NONE));
            var load = fixture.load();
            eq("positive load status", 7, load.status());
            bytes("load output", ABI, load.output());
            load.output()[1] = 42;
            fixture.targets()[1] = 73;
            eq("frozen registration mask", Map.of(55L, 2), fixture.registrations().orElseThrow().eventMasks());
            eq("load token expired", CalciteV1.STALE_CONTEXT,
                    keptCore[0].dispatch(6, keptToken[0], new byte[1], 0, 1));
            var frozen = fixture.registrations().orElseThrow();
            reject(fixture::load);
            for (int i = 0; i < 2; i++) {
                var output = fixture.call(0, TARGETS, NONE);
                eq("ordinary status", 0, output.status());
                bytes("target slice", TARGET_SLICE, output.output());
                output.output()[0] = 92;
                bytes("unchanged load target", ABI, fixture.targets());
                eq("registration unchanged", frozen, fixture.registrations().orElseThrow());
            }
            var rejected = fixture.call(1, TARGETS, NONE);
            eq("negative callback status", -10, rejected.status());
            bytes("negative callback does not publish", NONE, rejected.output());
            bytes("negative callback keeps load targets", ABI, fixture.targets());
            eq("negative callback keeps registration", frozen, fixture.registrations().orElseThrow());
            bytes("new loan output starts empty", NONE, fixture.call(2, TARGETS, NONE).output());
            eq("unsupported unload normalized", 0, fixture.unload().status());
            assertRetired(fixture);
            reject(fixture::unload);
        }
        eq("phase order", List.of(CalciteV1EndpointSession.Phase.LOAD, CalciteV1EndpointSession.Phase.CALL,
                CalciteV1EndpointSession.Phase.CALL, CalciteV1EndpointSession.Phase.CALL,
                CalciteV1EndpointSession.Phase.CALL, CalciteV1EndpointSession.Phase.UNLOAD), phases);
    }

    private static void rejectedLoad() {
        var invoked = new AtomicBoolean();
        try (var fixture = session((call, core) -> {
            eq("failed load stages output", 0, core.dispatch(7, call.token(), ABI, 0, ABI.length));
            eq("failed load stages registration", 0, core.dispatch(74, call.token(), new byte[8], 55, 1, 0));
            byte[] message = "rejected".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            eq("failed load diagnostic", 0, core.dispatch(4, call.token(), message, 1, 0, message.length));
            return -10;
        }, (call, core) -> { invoked.set(true); return 0; }, Optional.empty())) {
            var rejected = fixture.load();
            eq("failed load", -10, rejected.status());
            eq("failed load diagnostics retained", List.of(new CalciteV1Core.Log(1, "rejected")), rejected.logs());
            bytes("failed load output discarded", NONE, rejected.output());
            assertRetired(fixture);
            reject(fixture::load);
            reject(fixture::unload);
            eq("no call after failed load", false, invoked.get());
        }
    }

    private static void absentUnloadAndClose() {
        try (var fixture = session((call, core) -> 0, (call, core) -> 0, Optional.empty())) {
            fixture.load();
            eq("absent unload normalized", 0, fixture.unload().status());
            assertRetired(fixture);
        }
        var unloaded = new AtomicBoolean();
        try (var fixture = session((call, core) -> 0, (call, core) -> 0,
                Optional.of((call, core) -> {unloaded.set(true); return 0;}))) {
            fixture.load();
        }
        eq("close only revokes", false, unloaded.get());
    }

    private static void throwingAndReentry() throws InterruptedException {
        var owner = new CalciteV1EndpointSession[1];
        var coreEscaped = new CalciteV1Core[1];
        var tokenEscaped = new CalciteV1.ContextToken[1];
        try (var fixture = session((call, core) -> {
            eq("not published while load hook runs", true, owner[0].registrations().isEmpty());
            reject(owner[0]::load);
            reject(owner[0]::close);
            return 0;
        }, (call, core) -> {
            coreEscaped[0] = core;
            tokenEscaped[0] = call.token();
            throw new IllegalStateException("fixture hook stopped");
        }, Optional.empty())) {
            owner[0] = fixture;
            var rejected = new AtomicBoolean();
            Thread wrongThread = Thread.ofPlatform().start(() -> {
                reject(fixture::load);
                rejected.set(true);
            });
            wrongThread.join();
            eq("wrong owner rejected", true, rejected.get());
            fixture.load();
            reject(() -> fixture.call(0, TARGETS, NONE));
            assertRetired(fixture);
            eq("fault closes the loan", CalciteV1.STALE_CONTEXT,
                    coreEscaped[0].dispatch(6, tokenEscaped[0], new byte[1], 0, 1));
        }
    }

    private static CalciteV1EndpointSession session(CalciteV1EndpointSession.Hook load,
                                                     CalciteV1EndpointSession.Hook call,
                                                     Optional<CalciteV1EndpointSession.Hook> unload) {
        return new CalciteV1EndpointSession("fixture", 1, 1, REGISTRATION, new CalciteV1EndpointSession.Hooks(load, call, unload));
    }

    private static void assertRetired(CalciteV1EndpointSession fixture) {
        eq("retired state", CalciteV1EndpointSession.State.CLOSED, fixture.state());
        eq("registration retired", true, fixture.registrations().isEmpty());
        bytes("targets retired", NONE, fixture.targets());
    }

    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("invalid lifecycle operation accepted");
    }

    private static void bytes(String label, byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError(label + ": " + Arrays.toString(actual));
    }

    private static void eq(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
