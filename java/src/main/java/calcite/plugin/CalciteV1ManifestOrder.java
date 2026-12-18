package calcite.plugin;

import calcite.plugin.CalciteV1ManifestDigest.Version;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Original dependency order over detached, already parsed manifest rows. Does not load plugins. */
public final class CalciteV1ManifestOrder {
    private CalciteV1ManifestOrder() {}

    public record Dependency(String id, CalciteV1VersionRequirement requirement, boolean soft) {
        public Dependency { Objects.requireNonNull(id); Objects.requireNonNull(requirement); }
    }

    public record Manifest(String id, Version version, List<Dependency> dependencies) {
        public Manifest {
            Objects.requireNonNull(id);
            Objects.requireNonNull(version);
            dependencies = List.copyOf(dependencies);
        }
    }

    public sealed interface Problem permits Missing, VersionMismatch, DependencyFailed, Cycle {}
    public record Missing(String dependency, String requirement) implements Problem {}
    public record VersionMismatch(String dependency, String requirement, Version found) implements Problem {}
    public record DependencyFailed(String dependency) implements Problem {}
    public record Cycle(List<String> stuck) implements Problem {
        public Cycle { stuck = List.copyOf(stuck); }
    }
    public record Failure(int index, Problem problem) {}
    public record Ordered(List<Integer> order, List<Failure> failed) {
        public Ordered { order = List.copyOf(order); failed = List.copyOf(failed); }
    }

    /** Accepts a set of unique candidate IDs after duplicate discovery. Returns their original indices. */
    public static Ordered order(List<Manifest> manifests) {
        int n = manifests.size();
        var at = new HashMap<String, Integer>();
        var before = new ArrayList<List<Integer>>();
        var hard = new ArrayList<List<Integer>>();
        var problems = new Problem[n];
        for (int i = 0; i < n; i++) {
            if (at.putIfAbsent(manifests.get(i).id(), i) != null)
                throw new IllegalArgumentException("manifest ordering needs unique plugin IDs");
            before.add(new ArrayList<>());
            hard.add(new ArrayList<>());
        }
        for (int i = 0; i < n; i++) {
            for (Dependency dependency : manifests.get(i).dependencies()) {
                Integer j = at.get(dependency.id());
                boolean firstRequiredIssue = !dependency.soft() && problems[i] == null;
                if (j == null) {
                    if (firstRequiredIssue) problems[i] = new Missing(dependency.id(), dependency.requirement().text());
                    continue;
                }
                var found = manifests.get(j).version();
                if (!dependency.requirement().matches(found)) {
                    if (firstRequiredIssue) problems[i] = new VersionMismatch(dependency.id(), dependency.requirement().text(), found);
                    continue;
                }
                before.get(i).add(j);
                if (!dependency.soft()) hard.get(i).add(j);
            }
        }
        spread(manifests, hard, problems);
        markHardCycles(manifests, hard, problems);

        var done = new boolean[n];
        var result = new ArrayList<Integer>();
        while (true) {
            int pick = next(manifests, before, hard, done, problems, false);
            if (pick < 0) pick = next(manifests, before, hard, done, problems, true);
            if (pick < 0) break;
            done[pick] = true;
            result.add(pick);
        }
        var failed = new ArrayList<Failure>();
        for (int i = 0; i < n; i++) if (problems[i] != null) failed.add(new Failure(i, problems[i]));
        return new Ordered(result, failed);
    }

    private static void spread(List<Manifest> manifests, List<List<Integer>> hard, Problem[] problems) {
        boolean changed;
        do {
            changed = false;
            for (int i = 0; i < problems.length; i++) {
                if (problems[i] != null) continue;
                for (int dependency : hard.get(i)) {
                    if (problems[dependency] == null) continue;
                    problems[i] = new DependencyFailed(manifests.get(dependency).id());
                    changed = true;
                    break;
                }
            }
        } while (changed);
    }

    private static void markHardCycles(List<Manifest> manifests, List<List<Integer>> hard, Problem[] problems) {
        var reached = new boolean[problems.length];
        boolean changed;
        do {
            changed = false;
            for (int i = 0; i < reached.length; i++) {
                if (reached[i] || problems[i] != null || hard.get(i).stream().anyMatch(j -> !reached[j])) continue;
                reached[i] = true;
                changed = true;
            }
        } while (changed);
        var stuck = new ArrayList<String>();
        for (int i = 0; i < reached.length; i++) if (!reached[i] && problems[i] == null) stuck.add(manifests.get(i).id());
        if (stuck.isEmpty()) return;
        stuck.sort(String::compareTo);
        var cycle = new Cycle(stuck);
        for (int i = 0; i < reached.length; i++) if (!reached[i] && problems[i] == null) problems[i] = cycle;
    }

    private static int next(List<Manifest> manifests, List<List<Integer>> before, List<List<Integer>> hard,
                            boolean[] done, Problem[] problems, boolean waiveSoftCycle) {
        int pick = -1;
        for (int i = 0; i < done.length; i++) {
            if (done[i] || problems[i] != null || (pick >= 0 && manifests.get(i).id().compareTo(manifests.get(pick).id()) >= 0))
                continue;
            if (waiveSoftCycle && hard.get(i).stream().anyMatch(j -> !done[j])) continue;
            boolean ready = true;
            for (int dependency : before.get(i)) {
                if (done[dependency] || problems[dependency] != null) continue;
                // Only waive an outstanding soft edge when its target is in the same cycle.
                if (!waiveSoftCycle || !waitsOn(dependency, i, before, done, problems)) {
                    ready = false;
                    break;
                }
            }
            if (ready) pick = i;
        }
        return pick;
    }

    private static boolean waitsOn(int start, int target, List<List<Integer>> before, boolean[] done, Problem[] problems) {
        var seen = done.clone();
        var pending = new ArrayDeque<Integer>();
        pending.push(start);
        seen[start] = true;
        while (!pending.isEmpty()) {
            int i = pending.pop();
            if (i == target) return true;
            for (int dependency : before.get(i)) {
                if (seen[dependency] || problems[dependency] != null) continue;
                seen[dependency] = true;
                pending.push(dependency);
            }
        }
        return false;
    }
}
