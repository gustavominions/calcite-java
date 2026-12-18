package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Pure compatibility report from audited descriptor and operator metadata. Never authorizes a loader. */
public final class CalciteV1LoaderPreview {
    private static final long U32_MAX = 0xffff_ffffL, DEFAULT_GRANTS = 0x1ffL;
    private static final int MAX_REQUESTS = 256, MAX_NAMES = 256, MAX_PLUGINS = 1024;
    private static final int MOST_TICK_MS = 60_000, MOST_WORLDGEN_MS = 600_000, MOST_HEAP_MIB = 1024;
    private static final long RAW_FEATURE = 1L << CalciteV1Catalog.FEATURES.get("raw_packets");
    private static final Pattern PLUGIN_ID = Pattern.compile("[a-z][a-z0-9_-]{0,63}");
    private static final Map<String, Integer> CAP = CalciteV1Catalog.CAPABILITIES;
    private static final List<String> BIT_ORDER = CAP.entrySet().stream()
            .sorted(Map.Entry.comparingByValue()).map(Map.Entry::getKey).toList();

    private CalciteV1LoaderPreview() {}

    /** Already parsed manifest fields; this is not a TOML parser or archive reader. */
    public record Descriptor(String id, long abiMajor, long abiMinor, List<Long> protocolPins, List<String> requested) {
        public Descriptor {
            requireId(id);
            if (abiMajor < 0 || abiMajor > U32_MAX || abiMinor < 0 || abiMinor > U32_MAX)
                throw new IllegalArgumentException("manifest ABI must be unsigned 32-bit major and minor");
            if (protocolPins.size() > MAX_REQUESTS || requested.size() > MAX_REQUESTS)
                throw new IllegalArgumentException("manifest metadata exceeds preview bounds");
            protocolPins = List.copyOf(protocolPins);
            var unique = new LinkedHashSet<String>();
            for (String name : requested) {
                if (name.length() > MAX_NAMES || name.getBytes(StandardCharsets.UTF_8).length > MAX_NAMES)
                    throw new IllegalArgumentException("capability request name exceeds preview bound");
                unique.add(name);
            }
            requested = List.copyOf(unique);
        }
    }

    public record Target(long abiMajor, long protocol, long features) {
        public Target {
            if (abiMajor < 0 || abiMajor > U32_MAX || protocol < 0)
                throw new IllegalArgumentException("invalid preview target ABI or protocol");
        }
    }

    public record Budgets(int tickMillis, int worldgenMillis, int heapMiB) {
        public Budgets {
            limit(tickMillis, MOST_TICK_MS);
            limit(worldgenMillis, MOST_WORLDGEN_MS);
            limit(heapMiB, MOST_HEAP_MIB);
        }
        public static Budgets defaults() { return new Budgets(10, 500, 256); }
    }

    /** Null is an absent parsed override, not a zero budget. */
    public record BudgetPatch(Integer tickMillis, Integer worldgenMillis, Integer heapMiB) {
        public BudgetPatch {
            if (tickMillis != null) limit(tickMillis, MOST_TICK_MS);
            if (worldgenMillis != null) limit(worldgenMillis, MOST_WORLDGEN_MS);
            if (heapMiB != null) limit(heapMiB, MOST_HEAP_MIB);
        }
        public static BudgetPatch inherit() { return new BudgetPatch(null, null, null); }
        private Budgets apply(Budgets defaults) {
            return new Budgets(tickMillis == null ? defaults.tickMillis() : tickMillis,
                    worldgenMillis == null ? defaults.worldgenMillis() : worldgenMillis,
                    heapMiB == null ? defaults.heapMiB() : heapMiB);
        }
    }

    public record Rule(Set<String> grant, Set<String> deny, BudgetPatch budgets) {
        public Rule {
            grant = Set.copyOf(grant);
            deny = Set.copyOf(deny);
            if (!CAP.keySet().containsAll(grant) || !CAP.keySet().containsAll(deny))
                throw new IllegalArgumentException("unknown capability in operator preview");
            Objects.requireNonNull(budgets);
        }
    }
    private static final Rule NO_RULE = new Rule(Set.of(), Set.of(), BudgetPatch.inherit());

    /** Trusted operator inputs supplied by the caller. No config file or trust state is changed. */
    public record OperatorPolicy(Set<String> trusted, Map<String, Rule> rules, Budgets defaults) {
        public OperatorPolicy {
            if (trusted.size() > MAX_PLUGINS || rules.size() > MAX_PLUGINS)
                throw new IllegalArgumentException("too many policy entries for a preview");
            trusted = Set.copyOf(trusted);
            rules = Map.copyOf(rules);
            trusted.forEach(CalciteV1LoaderPreview::requireId);
            rules.keySet().forEach(CalciteV1LoaderPreview::requireId);
            Objects.requireNonNull(defaults);
        }
    }

    public enum RefusalReason { RESERVED_ID, ABI_MAJOR, PROTOCOL_PIN }
    public sealed interface Result permits Refused, Report {}
    public record Refused(String plugin, RefusalReason reason) implements Result {}
    /** Compatibility facts only: no library, feature, capability or live session is authorized. */
    public record Report(String plugin, long predictedCapMask, List<String> denied, List<String> unknown,
                         long predictedFeatures, Budgets budgets) implements Result {
        public Report { denied = List.copyOf(denied); unknown = List.copyOf(unknown); }
    }

    /** Loader's ID, ABI-major and protocol-pin checks; not an artifact compatibility decision. */
    public static Result inspect(Descriptor manifest, Target host, OperatorPolicy policy) {
        String id = manifest.id();
        if ("minecraft".equals(id) || "calcite".equals(id)) return new Refused(id, RefusalReason.RESERVED_ID);
        if (manifest.abiMajor() != host.abiMajor()) return new Refused(id, RefusalReason.ABI_MAJOR);
        if (!manifest.protocolPins().isEmpty() && !manifest.protocolPins().contains(host.protocol()))
            return new Refused(id, RefusalReason.PROTOCOL_PIN);

        var rule = policy.rules().getOrDefault(id, NO_RULE);
        boolean trusted = policy.trusted().contains(id);
        long grantMask = 0;
        var denied = new ArrayList<String>();
        var unknown = new ArrayList<String>();
        for (String name : manifest.requested()) {
            var bit = CAP.get(name);
            if (bit == null) {
                unknown.add(name);
                continue;
            }
            long mask = 1L << bit;
            boolean explicit = rule.grant().contains(name);
            boolean refused = rule.deny().contains(name);
            // Preserve the pinned loader's two different precedences for a diagnostic report.
            boolean allowed = "session_op".equals(name) ? explicit && !refused
                    : trusted || explicit || ((DEFAULT_GRANTS & mask) != 0 && !refused);
            if (allowed) grantMask |= mask;
            else denied.add(name);
        }
        long features = manifest.protocolPins().isEmpty() ? host.features() & ~RAW_FEATURE : host.features();
        return new Report(id, grantMask, denied, unknown, features, rule.budgets().apply(policy.defaults()));
    }

    /** Known names in original bit order; unknown bits are ignored. */
    public static List<String> capabilityNames(long mask) {
        var names = new ArrayList<String>();
        for (String name : BIT_ORDER)
            if ((mask & (1L << CAP.get(name))) != 0) names.add(name);
        return List.copyOf(names);
    }

    private static void requireId(String id) {
        if (id.length() > 64 || !PLUGIN_ID.matcher(id).matches()) throw new IllegalArgumentException("invalid plugin ID");
    }

    private static void limit(int value, int max) {
        if (value < 1 || value > max) throw new IllegalArgumentException("budget override outside upstream range 1.." + max);
    }
}
