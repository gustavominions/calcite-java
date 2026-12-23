package calcite.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Weighted vanilla-style path search from world/path_finder.calx. The graph supplies the
 * start block, ordered neighbor evaluations, terrain classes and maluses. This does not
 * implement the upstream walking/flying/swimming evaluators.
 */
public final class MobPathSearch {
    private MobPathSearch() {}

    public record Candidate(BlockPos pos, int kind, float malus) {
        public Candidate {
            Objects.requireNonNull(pos);
            if (!Float.isFinite(malus)) throw new IllegalArgumentException("The path malus must be finite");
        }
    }

    public interface Neighbors { List<Candidate> of(BlockPos pos); }

    public record Limits(float range, int reach, int maxVisited, float multiplier, boolean acrossOnly, boolean debug) {
        public Limits {
            if (!Float.isFinite(range) || !Float.isFinite(multiplier) || range < 0 || multiplier < 0 || reach < 0 || maxVisited < 0) {
                throw new IllegalArgumentException("invalid path limits");
            }
        }
    }

    public record Node(BlockPos pos, int kind, float malus, boolean closed, float walked, float cost) {}
    public record Debug(List<Node> open, List<Node> closed, List<BlockPos> targets) {}
    public record Path(List<Node> nodes, BlockPos target, float distance, boolean reached, Optional<Debug> debug) {}

    private static final class Step {
        private final Candidate cell;
        private Step previous;
        private float g, f, walked;
        private int index = -1;
        private boolean closed;
        private Step(Candidate cell) { this.cell = cell; }
        private BlockPos pos() { return cell.pos(); }
        private Node read() { return new Node(cell.pos(), cell.kind(), cell.malus(), closed, walked, f); }
    }

    /** Indexed by the native path finder's int hash, including its existing collisions. */
    private static final class Steps {
        private int[] keys=new int[16];
        private Step[] values=new Step[16];
        private int size;

        private int find(int key){
            int h=key^(key>>>16);
            h*=0x7feb352d;h^=h>>>15;h*=0x846ca68b;h^=h>>>16;
            int mask=values.length-1,slot=h&mask;
            while(values[slot]!=null&&keys[slot]!=key)slot=(slot+1)&mask;
            return slot;
        }
        Step get(int key){return values[find(key)];}
        void put(int key,Step value){
            int slot=find(key);
            if(values[slot]==null){
                if(size*3>=values.length*2){grow();slot=find(key);}
                size++;
            }
            keys[slot]=key;values[slot]=value;
        }
        Step getOrCreate(int key,Candidate candidate){
            int slot=find(key);
            var old=values[slot];
            if(old!=null)return old;
            if(size*3>=values.length*2){grow();slot=find(key);}
            var step=new Step(candidate);
            keys[slot]=key;values[slot]=step;size++;
            return step;
        }
        private void grow(){
            var oldKeys=keys;var oldValues=values;
            keys=new int[oldKeys.length*2];values=new Step[keys.length];
            for(int i=0;i<oldKeys.length;i++)if(oldValues[i]!=null){
                int slot=find(oldKeys[i]);keys[slot]=oldKeys[i];values[slot]=oldValues[i];
            }
        }
    }

    private static final class Target {
        private final BlockPos pos;
        private Step closest;
        private float h = Float.MAX_VALUE;
        private boolean reached;
        private Target(BlockPos pos) { this.pos = pos; }
    }

    private record NodeKey(BlockPos pos) {
        @Override public int hashCode() { return nodeHash(pos); }
    }

    public static Optional<Path> find(Candidate start, List<BlockPos> targets, Neighbors next, Limits limits) {
        if (targets.isEmpty()) return Optional.empty();
        List<Target> ordered = targetOrder(targets).stream().map(Target::new).toList();
        var nodes=new Steps();
        Step first = new Step(start);
        nodes.put(nodeHash(start.pos()),first);
        first.f = bestHeuristic(first, ordered);
        Heap open = new Heap();
        open.add(first);
        int most = (int) (limits.maxVisited() * limits.multiplier()), count = 0;
        boolean reached = false;
        HashSet<NodeKey> closed = limits.debug() ? new HashSet<>() : null;
        while (!open.empty()) {
            if (++count >= most) break;
            Step current = open.pop();
            current.closed = true;
            for (Target goal : ordered) {
                if (manhattan(current.pos(), goal.pos) <= limits.reach()) {
                    goal.reached = true;
                    reached = true;
                }
            }
            if (reached) break;
            if (closed != null) closed.add(new NodeKey(current.pos()));
            if (distance(current.pos(), start.pos()) >= limits.range()) continue;
            for (Candidate candidate : next.of(current.pos())) {
                Step step=nodes.getOrCreate(nodeHash(candidate.pos()),candidate);
                if (step.closed) continue;
                float delta = limits.acrossOnly() ? across(current.pos(), step.pos()) : distance(current.pos(), step.pos());
                float walked = current.walked + delta;
                step.walked = walked;
                float g = current.g + delta + candidate.malus();
                if (walked < limits.range() && (step.index < 0 || g < step.g)) {
                    step.previous = current;
                    step.g = g;
                    float cost = g + bestHeuristic(step, ordered) * 1.5F;
                    if (step.index < 0) {
                        step.f = cost;
                        open.add(step);
                    } else open.cost(step, cost);
                }
            }
        }
        Path best = null;
        for (Target goal : selectionOrder(ordered, reached)) {
            if (goal.closest == null) continue;
            var path = reconstruct(goal, reached);
            if (best == null || (reached ? path.nodes().size() < best.nodes().size()
                    : path.distance() < best.distance()
                    || (path.distance() == best.distance() && path.nodes().size() < best.nodes().size()))) {
                best = path;
            }
        }
        if (best != null && closed != null) {
            Debug info = new Debug(open.steps.stream().map(Step::read).toList(),
                    closed.stream().map(k -> nodes.get(k.hashCode()).read()).toList(),
                    ordered.stream().map(t -> t.pos).toList());
            best = new Path(best.nodes(), best.target(), best.distance(), best.reached(), Optional.of(info));
        }
        return Optional.ofNullable(best);
    }

    private static List<BlockPos> targetOrder(List<BlockPos> targets) {
        if (targets.size() <= 1) return List.copyOf(targets);
        var unique = new HashSet<BlockPos>();
        for (BlockPos target : targets) unique.add(target);
        var ordered = new HashSet<NodeKey>();
        for (BlockPos target : unique) ordered.add(new NodeKey(target));
        return ordered.stream().map(NodeKey::pos).toList();
    }

    private static List<Target> selectionOrder(List<Target> targets, boolean reached) {
        if (targets.size() <= 1 || !reached) return targets;
        int n = targets.size();
        var set = new HashSet<NodeKey>(n < 3 ? n + 1 : (int) (n / .75F + 1));
        var ids = new HashMap<BlockPos, Target>();
        for (Target t : targets) if (t.reached) {
            set.add(new NodeKey(t.pos));
            ids.put(t.pos, t);
        }
        return set.stream().map(k -> ids.get(k.pos())).toList();
    }

    private static float bestHeuristic(Step node, List<Target> targets) {
        float min = Float.MAX_VALUE;
        for (Target t : targets) {
            float distance = distance(node.pos(), t.pos);
            if (distance < t.h) {
                t.h = distance;
                t.closest = node;
            }
            if (distance < min) min = distance;
        }
        return min;
    }

    private static Path reconstruct(Target goal, boolean reached) {
        var path = new ArrayList<Node>();
        for (Step n = goal.closest; n != null; n = n.previous) path.add(n.read());
        Collections.reverse(path);
        return new Path(List.copyOf(path), goal.pos, manhattan(path.getLast().pos(), goal.pos), reached, Optional.empty());
    }

    private static int nodeHash(BlockPos p) {
        int x = p.x(), y = p.y(), z = p.z();
        int h = y & 255 | (x & 32767) << 8 | (z & 32767) << 24;
        if (x < 0) h |= 0x80000000;
        if (z < 0) h |= 32768;
        return h;
    }

    private static float distance(BlockPos a, BlockPos b) {
        int x = b.x() - a.x(), y = b.y() - a.y(), z = b.z() - a.z();
        int sq = x * x + y * y + z * z;
        if (sq == 1) return 1;
        if (sq == 2) return 1.4142135F;
        if (sq == 3) return 1.7320508F;
        float fx = x, fy = y, fz = z;
        return (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
    }

    private static float across(BlockPos a, BlockPos b) {
        float x = b.x() - a.x(), z = b.z() - a.z();
        return (float) Math.sqrt(x * x + z * z);
    }

    private static float manhattan(BlockPos a, BlockPos b) {
        return (float) Math.abs(b.x() - a.x()) + (float) Math.abs(b.y() - a.y()) + (float) Math.abs(b.z() - a.z());
    }

    /** BinaryHeap from the upstream path finder, including the right-child choice on equal cost. */
    private static final class Heap {
        private final List<Step> steps = new ArrayList<>();
        private boolean empty() { return steps.isEmpty(); }
        private void add(Step next) { steps.add(next); up(steps.size() - 1); }
        private Step pop() {
            Step top = steps.getFirst(), last = steps.removeLast();
            if (!steps.isEmpty()) {
                steps.set(0, last);
                down(0);
            }
            top.index = -1;
            return top;
        }
        private void cost(Step step, float value) {
            float old = step.f;
            step.f = value;
            if (value < old) up(step.index);
            else down(step.index);
        }
        private void put(int at, Step s) { steps.set(at, s); s.index = at; }
        private void up(int i) {
            Step s = steps.get(i);
            while (i > 0) {
                int parent = (i - 1) >> 1;
                Step p = steps.get(parent);
                if (!(s.f < p.f)) break;
                put(i, p);
                i = parent;
            }
            put(i, s);
        }
        private void down(int i) {
            Step s = steps.get(i);
            while (true) {
                int left = 1 + (i << 1), right = left + 1;
                if (left >= steps.size()) break;
                float leftCost = steps.get(left).f, rightCost = right < steps.size() ? steps.get(right).f : Float.POSITIVE_INFINITY;
                int child = leftCost < rightCost ? left : right;
                float costs = leftCost < rightCost ? leftCost : rightCost;
                if (!(costs < s.f)) break;
                put(i, steps.get(child));
                i = child;
            }
            put(i, s);
        }
    }
}
