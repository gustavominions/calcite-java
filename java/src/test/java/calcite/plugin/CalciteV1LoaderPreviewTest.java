package calcite.plugin;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static calcite.plugin.CalciteV1LoaderPreview.*;

public final class CalciteV1LoaderPreviewTest {
    private static final Target HOST = new Target(1, 779, 129);
    private static final OperatorPolicy DEFAULT = new OperatorPolicy(Set.of(), Map.of(), Budgets.defaults());
    private CalciteV1LoaderPreviewTest() {}

    public static void main(String[] args) {
        capabilityMatrix();
        descriptorAndRules();
        refusalAndValidation();
        System.out.println("CalciteV1LoaderPreviewTest: ok (original policy matrix, descriptor gating, budget overrides and pure ABI checks)");
    }

    private static void capabilityMatrix() {
        var every = capabilityNames(0xfffff);
        if (!every.equals(List.of("events", "commands", "world_write", "player_admin", "persistence", "messaging",
                "virtual", "files", "sqlite", "registries", "providers", "dynamic_worlds", "console", "net_http", "sockets",
                "raw_packets", "auth", "modded_clients", "session_op", "management_rpc")))
            throw new AssertionError("pinned capability bit/name order");
        if (!capabilityNames(Long.MIN_VALUE).isEmpty()) throw new AssertionError("unknown mask bits");
        long[] expected = {511, 0, 1_048_575, 786_431, 786_431, 786_431, 1_048_575, 786_431};
        for (int i = 0; i < expected.length; i++) {
            var trusted = (i & 4) != 0 ? Set.of("fixture") : Set.<String>of();
            var flags = Set.copyOf(every);
            var give = (i & 2) != 0 ? flags : Set.<String>of();
            var deny = (i & 1) != 0 ? flags : Set.<String>of();
            var p = new OperatorPolicy(trusted, Map.of("fixture", new Rule(give, deny, BudgetPatch.inherit())), Budgets.defaults());
            var checked = report(inspect(new Descriptor("fixture", 1, 1, List.of(), every), HOST, p));
            if (checked.predictedCapMask() != expected[i] || !checked.unknown().isEmpty())
                throw new AssertionError("matrix case " + i + ": " + checked.predictedCapMask());
        }
    }

    private static void descriptorAndRules() {
        var limited = new Rule(Set.of("files", "console", "providers", "session_op"),
                Set.of("events", "files", "sqlite", "providers", "session_op"), new BudgetPatch(60_000,600_000,1024));
        var explicit = new Rule(Set.of("session_op","console"), Set.of(), new BudgetPatch(25,null,null));
        var operator = new OperatorPolicy(Set.of("trusted"),Map.of("limited",limited,"explicit",explicit), Budgets.defaults());

        var plain = new Descriptor("plain",1,9,List.of(),
                List.of("events","files","console","session_op","bogus","events","raw_packets","missing"));
        if (plain.requested().size() != 7) throw new AssertionError("manifest deduplication");
        var dc = report(inspect(plain,HOST,operator));
        if (dc.predictedCapMask() != 129 || dc.predictedFeatures() != 1 || !dc.budgets().equals(new Budgets(10,500,256))
                || !dc.denied().equals(List.of("console","session_op","raw_packets"))
                || !dc.unknown().equals(List.of("bogus","missing")))
            throw new AssertionError("default metadata decisions " + dc);
        var bounds = report(inspect(new Descriptor("limited",1,1,List.of(),
                List.of("events","files","sqlite","providers","console","session_op")),HOST,operator));
        if (bounds.predictedCapMask() != 5248 || !bounds.denied().equals(List.of("events","sqlite","session_op"))
                || !bounds.budgets().equals(new Budgets(60_000,600_000,1024)))
            throw new AssertionError("typed rule did not match original parse");
        var picked = report(inspect(new Descriptor("explicit", 1, 1,List.of(),List.of("session_op")),HOST,operator));
        if (picked.predictedCapMask() != 262_144 || !picked.denied().isEmpty() || !picked.budgets().equals(new Budgets(25,500,256)))
            throw new AssertionError("unrequested grant or wrong partial budget");
        var trusted = report(inspect(new Descriptor("trusted",1,1,List.of(),List.of("events","raw_packets","session_op")),HOST,operator));
        if (trusted.predictedCapMask() != 32769 || !trusted.denied().equals(List.of("session_op")))
            throw new AssertionError("trusted bypassed session_op guard");

        var pinned = report(inspect(new Descriptor("trusted",1,1,List.of(778L,779L),List.of("raw_packets")),HOST,operator));
        var net = CalciteV1.ContextToken.make(CalciteV1.Scope.NET,false,1,0);
        var global = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,2,0);
        // Only ask the pure ABI metadata checker; no invocation is installed in a host.
        if (gate(123,net,trusted.predictedCapMask(),trusted.predictedFeatures()) != -4
                || gate(123,net,pinned.predictedCapMask(),pinned.predictedFeatures()) != 0
                || gate(123,net,0,pinned.predictedFeatures()) != -7
                || gate(85,global,dc.predictedCapMask(),1) != -7)
            throw new AssertionError("pure gate did not match pinned metadata");
        var high = report(inspect(plain,new Target(1,779,Long.MIN_VALUE | 129),DEFAULT));
        if (high.predictedFeatures() != (Long.MIN_VALUE | 1))
            throw new AssertionError("preview changed unrelated host bits");
        var future = report(inspect(new Descriptor("future",1,0xffff_ffffL,List.of(779L),List.of()),HOST,operator));
        if (future.predictedCapMask() != 0 || future.predictedFeatures() != 129)
            throw new AssertionError("future minor was refused or expanded the host feature set");
    }

    private static void refusalAndValidation() {
        refused("calcite",2,List.of(778L),RefusalReason.RESERVED_ID);
        refused("minecraft",1,List.of(),RefusalReason.RESERVED_ID);
        refused("bad-major",2,List.of(778L),RefusalReason.ABI_MAJOR);
        refused("wrong-wire",1,List.of(778L),RefusalReason.PROTOCOL_PIN);
        reject(() -> new Descriptor("Bad/name",1,1,List.of(),List.of()));
        reject(() -> new Descriptor("bad-abi",1,1L << 32,List.of(),List.of()));
        reject(() -> new Descriptor("bounds",1,1,List.of(),Collections.nCopies(257,"events")));
        reject(() -> new BudgetPatch(0,null,null));
        reject(() -> new BudgetPatch(60_001,null,null));
        reject(() -> new BudgetPatch(null,600_001,null));
        reject(() -> new BudgetPatch(null,null,1025));
        reject(() -> new Rule(Set.of("invalid"),Set.of(),BudgetPatch.inherit()));
    }

    private static int gate(int fn, CalciteV1.ContextToken token, long grant, long features) {
        return CalciteV1.checkCall(fn,token,new CalciteV1.Invocation(token,grant,features));
    }

    private static Report report(Result result) {
        if (!(result instanceof Report checked)) throw new AssertionError("metadata unexpectedly refused " + result);
        return checked;
    }
    private static void refused(String id,long major,List<Long> protocol,RefusalReason reason) {
        var result = inspect(new Descriptor(id,major,0,protocol,List.of()),HOST,DEFAULT);
        if (!result.equals(new Refused(id,reason))) throw new AssertionError("incorrect preflight refusal " + result);
    }
    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid loader preview input accepted");
    }
}
