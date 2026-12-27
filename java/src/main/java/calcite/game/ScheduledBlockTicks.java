package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Per-level loaded chunk scheduler translated from world/ticks.calx. Instantiate separately
 * for block and fluid ticks. This is region-owner-thread confined; the caller executes drained
 * callbacks. Cross-container ties follow the fastutil-compatible table used by vanilla.
 */
public final class ScheduledBlockTicks {
    private static final Comparator<Tick> INTRA_ORDER = Comparator.comparingInt(Tick::priority)
            .thenComparingLong(Tick::order);
    private static final Comparator<Tick> DRAIN_ORDER = Comparator.comparingLong(Tick::trigger)
            .thenComparing(INTRA_ORDER);
    private static final Comparator<Due> DUE_ORDER = Comparator.comparing(Due::head, INTRA_ORDER);

    public record Saved(int kind, BlockPos position, int delay, int priority) {
        public Saved { Objects.requireNonNull(position); }
    }

    public record Tick(int kind, BlockPos position, long trigger, int priority, long order) {
        public Tick { Objects.requireNonNull(position); }
        public Saved save(long time) { return new Saved(kind, position, (int) (trigger - time), priority); }
        private Place place() { return new Place(kind, position); }
    }

    public record Owned(ChunkPos chunk, Tick tick) {}
    private record Place(int kind, BlockPos position) {}
    private record Due(long key, Tick head) {}
    private record Alarm(long key, long at) implements Comparable<Alarm> {
        @Override public int compareTo(Alarm other) {
            int time = Long.compare(at, other.at);
            return time != 0 ? time : Long.compare(key, other.key);
        }
    }

    private static final class Container {
        private final PriorityQueue<Tick> queue = new PriorityQueue<>(DRAIN_ORDER);
        private Set<Place> places;
        private boolean placesIndexed;
        private DominantPlaces dominant;
        private List<Saved> pending;

        private Container(List<Saved> pending) {
            this.pending = List.copyOf(pending);
            placesIndexed=pending.isEmpty();
        }

        // Saved ticks retain full coordinates and kind, including relocated saves.
        // Do not allocate their membership while a saved body is parked.
        private void indexPlaces() {
            if (placesIndexed) return;
            placesIndexed=true;
            places=new HashSet<>();
            for (Saved saved : pending) places.add(new Place(saved.kind(), saved.position()));
        }

        private boolean addPlace(Tick tick) {
            indexPlaces();
            BlockPos p=tick.position();
            // Native u32.MAX is a sentinel, not a stock registry kind. Keep any
            // such raw Java fixture kind in ordinary full-position storage.
            if (dominant==null && tick.kind()!=-1 && (places==null||places.isEmpty()) && pending.isEmpty()) {
                dominant=new DominantPlaces(tick.kind(),p.x()>>4,p.z()>>4);
            }
            if(dominant!=null&&dominant.matches(tick.kind(),p))return dominant.insert(p);
            if(places==null)places=new HashSet<>();
            return places.add(tick.place());
        }

        private boolean has(int kind, BlockPos position) {
            if(dominant!=null&&dominant.matches(kind,position)) {
                if(dominant.has(position))return true;
            } else if(places!=null&&places.contains(new Place(kind,position)))return true;
            if(!placesIndexed)for (Saved saved : pending) {
                if (saved.kind() == kind && saved.position().equals(position)) return true;
            }
            return false;
        }

        private void removePlace(Tick tick) {
            if(dominant!=null&&dominant.matches(tick.kind(),tick.position()))dominant.remove(tick.position());
            else if(places!=null)places.remove(tick.place());
        }

        private Tick poll() {
            Tick n = queue.poll();
            if (n != null) {
                removePlace(n);
                if(queue.isEmpty()&&pending.isEmpty()) {
                    if(places!=null&&!places.isEmpty())places=null;
                    if(dominant!=null&&dominant.sections.size()>16)dominant=null;
                }
            }
            return n;
        }

        private List<Saved> save(long time) {
            var out = new ArrayList<>(pending);
            int first=out.size();
            long last=Long.MIN_VALUE;
            // Native pack skips stable sorting only when heap-array order is
            // already nondecreasing in subTickOrder (regardless of priority).
            for(Tick tick:queue) {
                if(tick.order()<last) {
                    out.subList(first,out.size()).clear();
                    break;
                }
                out.add(tick.save(time));
                last=tick.order();
            }
            if(out.size()!=first+queue.size()) {
                var ticks = new ArrayList<>(queue);
                ticks.sort(Comparator.comparingLong(Tick::order));
                for (Tick t : ticks) out.add(t.save(time));
            }
            return List.copyOf(out);
        }
    }

    /** Native ChunkTicks dominant block kind: one full 4096-cell bitset
     * per encountered section; all other kinds/cross-column rows use full keys. */
    private static final class DominantPlaces {
        final int kind,cx,cz;
        final ArrayList<Integer> sections=new ArrayList<>();
        final ArrayList<long[]> words=new ArrayList<>();
        int lastY=Integer.MIN_VALUE,lastSlot=-1;
        DominantPlaces(int kind,int cx,int cz) {this.kind=kind;this.cx=cx;this.cz=cz;}

        boolean matches(int kind,BlockPos p) {return this.kind==kind&&p.x()>>4==cx&&p.z()>>4==cz;}
        private static int cell(BlockPos p) {return ((p.y()&15)<<8)|((p.z()&15)<<4)|(p.x()&15);}
        private int find(int sy) {
            if(sy==lastY&&lastSlot>=0&&lastSlot<sections.size())return lastSlot;
            for(int i=0;i<sections.size();i++)if(sections.get(i)==sy)return i;
            return -1;
        }

        boolean has(BlockPos p) {
            int slot=find(p.y()>>4);
            if(slot<0)return false;
            int i=cell(p);
            return (words.get(slot)[i>>>6]&(1L<<(i&63)))!=0;
        }

        boolean insert(BlockPos p) {
            int sy=p.y()>>4,slot=find(sy);
            if(slot<0) {slot=sections.size();sections.add(sy);words.add(new long[64]);}
            lastY=sy;lastSlot=slot;
            int i=cell(p),w=i>>>6;
            long[] bits=words.get(slot);long bit=1L<<(i&63),old=bits[w];
            if((old&bit)!=0)return false;
            bits[w]=old|bit;return true;
        }

        void remove(BlockPos p) {
            int sy=p.y()>>4,slot=find(sy);
            if(slot<0)return;
            lastY=sy;lastSlot=slot;
            int i=cell(p);words.get(slot)[i>>>6]&=~(1L<<(i&63));
        }
    }

    /** Native LevelTicks ct_list/ct_keys/ct_map/ct_grid. The dense window is
     * authoritative for slots around the origin, not an independently mutable cache.
     * Swapping the tail repairs both indices; alarm/next table order stays independent. */
    private static final class ContainerIndex {
        private static final int HALF=64,WIDTH=128,NONE=-1;
        private ArrayList<Container> values=new ArrayList<>();
        private ArrayList<Long> keys=new ArrayList<>();
        private HashMap<Long,Integer> slots=new HashMap<>();
        private int[] grid;

        private static int gridSlot(long key) {
            int x=(int)key,z=(int)(key>>32);
            return x>=-HALF&&x<HALF&&z>=-HALF&&z<HALF?(z+HALF)*WIDTH+x+HALF:NONE;
        }

        private int slot(long key) {
            if(grid!=null) {
                int at=gridSlot(key);
                if(at!=NONE)return grid[at];
            }
            return slots.getOrDefault(key,NONE);
        }

        boolean containsKey(long key) { return slot(key)!=NONE; }

        Container get(long key) {
            int index=slot(key);
            return index==NONE?null:values.get(index);
        }

        void put(long key,Container ticks) {
            int index=slot(key);
            if(index!=NONE) {
                values.set(index,ticks);
                return;
            }
            int tail=values.size();
            values.add(ticks);keys.add(key);slots.put(key,tail);
            int at=gridSlot(key);
            if(at!=NONE) {
                if(grid==null) {
                    grid=new int[WIDTH*WIDTH];
                    Arrays.fill(grid,NONE);
                }
                grid[at]=tail;
            }
        }

        Container remove(long key) {
            int index=slot(key);
            if(index==NONE)return null;
            slots.remove(key);
            if(grid!=null) {
                int at=gridSlot(key);
                if(at!=NONE)grid[at]=NONE;
            }
            int last=values.size()-1;
            Container removed=values.get(index);
            Container tail=values.removeLast();
            long tailKey=keys.removeLast();
            if(index!=last) {
                values.set(index,tail);keys.set(index,tailKey);slots.put(tailKey,index);
                if(grid!=null) {
                    int at=gridSlot(tailKey);
                    if(at!=NONE)grid[at]=index;
                }
            }
            return removed;
        }

        void shrinkIdle() {
            if(!values.isEmpty()||!keys.isEmpty()||!slots.isEmpty())return;
            values=new ArrayList<>();keys=new ArrayList<>();slots=new HashMap<>();grid=null;
        }
    }

    private final ContainerIndex containers = new ContainerIndex();
    private final ChunkTickTable next = new ChunkTickTable();
    private final PriorityQueue<Alarm> alarms = new PriorityQueue<>();
    private final Set<Long> stalled = new HashSet<>();
    // Native LevelTicks loose_at / sweep_at: a relocated row can be due
    // before the first tick under its key, including a missing container.
    private long looseAt=Long.MAX_VALUE;
    private Long sweepAt;

    public void register(ChunkPos chunk) { register(chunk, List.of()); }

    public void register(ChunkPos chunk, List<Saved> saved) {
        settle();
        long key = chunk.pack();
        containers.put(key, new Container(saved));
        var at=next.get(key);
        if(at!=null)loosen(at);
    }

    public Optional<List<Saved>> unload(ChunkPos chunk, long time) {
        settle();
        long key = chunk.pack();
        next.remove(key);
        stalled.remove(key);
        Container gone = containers.remove(key);
        return gone == null ? Optional.empty() : Optional.of(gone.save(time));
    }

    /** Idle release is only of container storage; next-tick order, stalled and
     * stale/relocated alarms can still be observable after the last container goes. */
    public void shrinkIdle() { containers.shrinkIdle(); }

    public boolean loaded(ChunkPos chunk) { return containers.containsKey(chunk.pack()); }

    /** Pending saved delays take effect at first tick, not at chunk registration. */
    public void unpack(ChunkPos chunk, long gameTime) {
        settle();
        long key = chunk.pack();
        Container c = containers.get(key);
        if (c == null || c.pending.isEmpty()) return;
        c.indexPlaces();
        long order = -((long) c.pending.size());
        for (Saved n : c.pending) {
            var tick = new Tick(n.kind(), n.position(), gameTime + n.delay(), n.priority(), order++);
            c.queue.add(tick);
            if (tick == c.queue.peek()) noteByPosition(key,tick);
        }
        c.pending = List.of();
    }

    /** False if the destination chunk is unloaded; duplicates otherwise leave the prior tick intact. */
    public boolean schedule(Tick tick) {
        settle();
        long key = tick.position().chunk().pack();
        Container c = containers.get(key);
        if (c == null) return false;
        if (c.addPlace(tick)) {
            c.queue.add(tick);
            if (tick.equals(c.queue.peek())) noteNext(key, tick.trigger());
        }
        return true;
    }

    public boolean has(int kind, BlockPos position) {
        Container c = containers.get(position.chunk().pack());
        return c != null && c.has(kind, position);
    }

    public int count(ChunkPos chunk) {
        Container c = containers.get(chunk.pack());
        return c == null ? 0 : c.pending.size() + c.queue.size();
    }

    public long count() {
        long count = 0;
        for (Container c : containers.values) count += (long) c.pending.size() + c.queue.size();
        return count;
    }

    public Optional<List<Saved>> save(ChunkPos chunk, long time) {
        Container c = containers.get(chunk.pack());
        return c == null ? Optional.empty() : Optional.of(c.save(time));
    }

    /** Snapshot in hash-table traversal order, as observed by the rig's dump. */
    public List<Map.Entry<Long, Long>> nextTicks() {
        return next.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue())).toList();
    }

    /** Snapshot in Java heap-array order (not sorted), as exposed by LevelChunkTicks.getAll(). */
    public List<Tick> scheduled(ChunkPos chunk) {
        var c = containers.get(chunk.pack());
        return c == null ? List.of() : List.copyOf(c.queue);
    }

    public List<ChunkPos> due(long time) {
        settle();
        List<ChunkPos> chunks = new ArrayList<>();
        for (long key : next.keySet().stream().sorted().toList()) {
            Container c = containers.get(key);
            if (next.get(key) <= time && c != null && c.queue.peek() != null && c.queue.peek().trigger() <= time) {
                chunks.add(ChunkPos.unpack(key));
            }
        }
        return List.copyOf(chunks);
    }

    /** Recheck this chunk on the next pass, for example when it enters block-ticking range. */
    public void wakeStalled(ChunkPos chunk) {
        long key = chunk.pack();
        if (stalled.remove(key)) armKnown(key);
    }

    /** Check all due chunks against current readiness. Results retain the owning container. */
    public List<Owned> collect(long time, int limit, Set<ChunkPos> ticking) {
        return collect(time, limit, ticking, true);
    }

    /** Recheck stalled chunks only when readiness changes, not just when their region changes. */
    public List<Owned> collect(long time, int limit, Set<ChunkPos> ticking, boolean recheckStalled) {
        Objects.requireNonNull(ticking, "ticking");
        return collectInternal(time,limit,ticking::contains,recheckStalled,false);
    }

    /** Actual Level.take_block_ticks/take_fluid_ticks path: query readiness only
     * for due candidates, leaving an unconsumed sweep staged when none can run.
     * An owner with precise readiness notifications can skip global
     * rechecks on unchanged generations; other callers may request one. */
    public List<Owned> collectReady(long time,int limit,Predicate<ChunkPos> ticking) {
        return collectReady(time,limit,ticking,true);
    }

    public List<Owned> collectReady(long time,int limit,Predicate<ChunkPos> ticking,boolean recheckStalled) {
        return collectInternal(time,limit,Objects.requireNonNull(ticking),recheckStalled,true);
    }

    private List<Owned> collectInternal(long time,int limit,Predicate<ChunkPos> ticking,
                                        boolean recheckStalled,boolean deferEmptySweep) {
        if (limit < 0) throw new IllegalArgumentException("negative tick limit");
        var candidates=prepareDue(time,recheckStalled);
        if(candidates.isEmpty()&&sweepAt==null)return List.of();
        Set<Long> eligible=candidates.isEmpty()?Set.of():new HashSet<>();
        for(long key:candidates) {
            if(ticking.test(ChunkPos.unpack(key)))eligible.add(key);
            else stalled.add(key);
        }
        if(deferEmptySweep&&eligible.isEmpty())return List.of();
        sweepAt=null;
        PriorityQueue<Due> due = sortDue(time,eligible);

        List<Owned> out = new ArrayList<>();
        while (out.size() < limit && !due.isEmpty()) {
            long key = due.remove().key();
            ChunkPos chunk = ChunkPos.unpack(key);
            Container c = containers.get(key);
            out.add(new Owned(chunk, c.poll()));
            Due other = due.peek();
            Tick n = c.queue.peek();
            while (out.size() < limit && n != null && n.trigger() <= time
                    && (other == null || INTRA_ORDER.compare(n, other.head()) <= 0)) {
                out.add(new Owned(chunk, c.poll()));
                n = c.queue.peek();
            }
            if (n == null) continue;
            if (out.size() < limit && n.trigger() <= time) due.add(new Due(key, n));
            else noteByPosition(key,n);
        }
        for (Due d : due) noteByPosition(d.key(),d.head());
        return List.copyOf(out);
    }

    /** The native heap discovery stage. Caller must collect or defer actual
     * candidates. A sweep needed by a loose key is recorded, not applied until
     * the drain or an intervening owner mutation. */
    Set<Long> prepareDue(long time,boolean recheckStalled) {
        if(sweepAt!=null&&sweepAt!=time)settle();
        if(next.isEmpty())return Set.of();
        if(time>=looseAt)sweepAt=time;
        if((alarms.isEmpty()||alarms.peek().at()>time)&&(!recheckStalled||stalled.isEmpty()))return Set.of();
        var candidates=new HashSet<Long>();
        while(!alarms.isEmpty()&&alarms.peek().at()<=time) {
            Alarm alarm=alarms.remove();
            long key=alarm.key();
            Long at=next.get(key);
            if(at==null||at!=alarm.at()||stalled.contains(key))continue;
            var c=containers.get(key);
            Tick first=c==null?null:c.queue.peek();
            if(first!=null) {
                if(first.trigger()<=time)candidates.add(key);
                else noteNext(key,first.trigger());
            }
        }
        if(recheckStalled&&!stalled.isEmpty()) {
            var previous=new ArrayList<>(stalled);
            stalled.clear();
            for(long key:previous) {
                Long at=next.get(key);
                var c=containers.get(key);
                if(at==null||c==null)continue;
                if(at>time) {
                    arm(key,at);
                    continue;
                }
                Tick first=c.queue.peek();
                if(first!=null) {
                    if(first.trigger()<=time)candidates.add(key);
                    else noteNext(key,first.trigger());
                }
            }
        }
        return candidates;
    }

    /** Settle a pending loose-row sweep against the pre-mutation containers.
     * It does not execute callbacks or consume live due work. */
    private void settle() {
        if(sweepAt==null)return;
        long time=sweepAt;
        sweepAt=null;
        sortDue(time,Set.of());
    }

    private PriorityQueue<Due> sortDue(long time,Set<Long> eligible) {
        var queue=new PriorityQueue<>(DUE_ORDER);
        if(next.isEmpty())return queue;
        boolean sweeping=time>=looseAt;
        if(!sweeping&&eligible.isEmpty())return queue;
        var chosen=new HashMap<Long,Due>();
        if(!sweeping) {
            // No loose row is due, so only caller-eligible keys need inspection.
            for(long key:eligible) {
                Long at=next.get(key);
                if(at==null||at>time)continue;
                var c=containers.get(key);
                Tick first=c==null?null:c.queue.peek();
                if(first!=null&&first.trigger()>time)noteNext(key,first.trigger());
                else chosen.put(key,first==null?null:new Due(key,first));
            }
        } else {
            long loose=Long.MAX_VALUE;
            var later=new ArrayList<Map.Entry<Long,Long>>();
            for(var row:next.entrySet()) {
                long key=row.getKey(),at=row.getValue();
                var c=containers.get(key);
                Tick first=c==null?null:c.queue.peek();
                if(at<=time) {
                    if(first==null)chosen.put(key,null);
                    else if(first.trigger()>time)later.add(Map.entry(key,first.trigger()));
                    else if(eligible.contains(key))chosen.put(key,new Due(key,first));
                } else if(at<loose&&(first==null||first.trigger()>at))loose=at;
            }
            looseAt=loose;
            // Retime existing slots before removing selected keys, matching native.
            for(var row:later)noteNext(row.getKey(),row.getValue());
        }
        next.takeKeys(chosen.keySet(),key->{
            stalled.remove(key);
            Due d=chosen.get(key);
            if(d!=null)queue.add(d);
        });
        return queue;
    }

    private void loosen(long at){looseAt=Math.min(looseAt,at);}

    private void noteByPosition(long owner,Tick n) {
        // Native updateContainerScheduling uses the position's key even when
        // its saved tick physically belongs to another chunk container.
        long key=n.position().chunk().pack();
        noteNext(key,n.trigger());
        if(key!=owner) {
            loosen(n.trigger());
            Long old=next.get(owner);
            if(old!=null)loosen(old);
        }
    }

    private void noteNext(long key, long trigger) {
        next.put(key, trigger);
        stalled.remove(key);
        arm(key, trigger);
    }

    private void arm(long key, long trigger) {
        alarms.add(new Alarm(key, trigger));
        if (alarms.size() > 4L * next.size() + 64) {
            alarms.clear();
            next.forEach((k, at) -> {if(!stalled.contains(k))alarms.add(new Alarm(k, at));});
        }
    }

    private void armKnown(long key) {
        Long at = next.get(key);
        if (at != null) arm(key, at);
    }

    public List<Tick> inArea(BlockPos min, BlockPos max) {
        var out = new ArrayList<Tick>();
        visitArea(min, max, key -> {
            Container c = containers.get(key);
            for (Tick t : c.queue) if (inside(t.position(), min, max)) out.add(t);
        });
        return List.copyOf(out);
    }

    public void clearArea(BlockPos min, BlockPos max) {
        settle();
        visitArea(min, max, key -> {
            Container c = containers.get(key);
            Tick before = c.queue.peek();
            // PriorityQueue.removeIf repairs the heap once, rather than while its iterator advances.
            c.queue.removeIf(t -> {
                if (!inside(t.position(), min, max)) return false;
                c.removePlace(t);
                return true;
            });
            Tick after = c.queue.peek();
            if (Objects.equals(before, after)) return;
            if (after == null) {
                next.remove(key);
                stalled.remove(key);
            } else {
                noteByPosition(key,after);
            }
        });
    }

    private void visitArea(BlockPos min, BlockPos max, Consumer<Long> consumer) {
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) return;
        ChunkPos first = min.chunk(), last = max.chunk();
        List<ChunkPos> selected = new ArrayList<>();
        for (long key : containers.keys) {
            ChunkPos c = ChunkPos.unpack(key);
            if (c.x() >= first.x() && c.x() <= last.x() && c.z() >= first.z() && c.z() <= last.z()) selected.add(c);
        }
        selected.sort(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
        for (ChunkPos c : selected) consumer.accept(c.pack());
    }

    private static boolean inside(BlockPos p, BlockPos min, BlockPos max) {
        return p.x() >= min.x() && p.x() <= max.x() && p.y() >= min.y() && p.y() <= max.y()
                && p.z() >= min.z() && p.z() <= max.z();
    }

    public void scheduleMoved(List<Tick> ticks, int dx, int dy, int dz) {
        if (ticks.isEmpty()) return;
        long low = ticks.getFirst().order(), high = low;
        for (Tick t : ticks) {
            low = Math.min(low, t.order());
            high = Math.max(high, t.order());
        }
        for (Tick t : ticks) schedule(new Tick(t.kind(), t.position().offset(dx, dy, dz),
                t.trigger(), t.priority(), t.order() - low + high + 1));
    }
}
