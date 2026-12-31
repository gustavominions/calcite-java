package calcite.game;

// Port of upstream world/distance.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.world.ChunkLevelTracker;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongPredicate;
import java.util.function.LongConsumer;

/**
 * Deterministic owner-thread chunk load, simulation, and player distance graphs.
 * Callers control the order of dispatcher and main-thread work. This class holds no chunk data
 * and does not pretend that a newly scheduled holder is ready to tick or save.
 */
public final class ChunkDistanceManager {
    public static final int ENTITY_LEVEL = 31, BLOCK_LEVEL = 32, FULL_LEVEL = 33, LIGHT_BORDER = 34, MAX_LOADED = 44;
    private static final int NO_TICKET = MAX_LOADED + 1, NOT_SIMULATED = FULL_LEVEL, SPAWN_RADIUS = 8,
            PLAYER_RADIUS = 32, MAX_COORDINATE = 2_097_061;
    static final int QUEUE_LEVELS = 46;

    public enum Proximity { YES, CHECK, NO }
    public enum EntityReadiness { UNLOADED, WAITING, READY }

    private static final class MutableHolder {
        final long serial;
        long startsEpoch, borderEpoch, fullEpoch, blockEpoch;
        int level, previous = NO_TICKET, waiting;
        EntityReadiness readiness = EntityReadiness.UNLOADED;
        MutableHolder(long serial, int level) { this.serial = serial; this.level = level; }
        Holder snapshot() { return new Holder(serial,level,readiness,waiting); }
    }
    public record Holder(long serial,int level,EntityReadiness readiness,int waiting) {}
    public record Demand(long holderSerial, long epoch) {}
    @FunctionalInterface public interface EntityDemandListener { void changed(long chunk,boolean demanded); }
    private record Unload(long chunk,long serial) {}

    private final class Holders implements ChunkLevelTracker.LevelStore {
        final LinkedHashMap<Long,MutableHolder> active = new LinkedHashMap<>();
        final LinkedHashMap<Long,MutableHolder> pending = new LinkedHashMap<>();
        final ChunkTickTable dropping = new ChunkTickTable();
        final NearChunkLevels near = new NearChunkLevels();
        final LinkedHashSet<Long> changed = new LinkedHashSet<>();
        final LinkedHashSet<Long> blockOrder = new LinkedHashSet<>();
        final LinkedHashSet<Long> waitingOrder = new LinkedHashSet<>();
        final ArrayDeque<Unload> unloads = new ArrayDeque<>();
        long serial, demandEpoch;
        boolean modified;

        @Override public int level(long chunk) {
            int cached=near.get(chunk);
            if(cached>=0)return cached;
            if(cached==NearChunkLevels.NONE)return NO_TICKET;
            var holder = active.get(chunk);
            return holder == null || dropping.get(chunk) != null ? NO_TICKET : holder.level;
        }

        @Override public void setLevel(long chunk,int level) {
            var holder = active.get(chunk);
            int old = holder == null ? NO_TICKET : holder.level;
            if (old == level) return;
            if (level > MAX_LOADED && old > MAX_LOADED) {
                if (holder != null) changed.add(chunk);
                return;
            }
            if (holder != null) {
                holder.level = level;
                if (level <= MAX_LOADED) {
                    dropping.remove(chunk);
                    near.set(chunk,level);
                } else {
                    dropping.put(chunk,0L);
                    near.remove(chunk);
                }
            } else if (level <= MAX_LOADED) {
                holder = pending.remove(chunk);
                if (holder == null) {
                    if (Math.abs(x(chunk)) > MAX_COORDINATE || Math.abs(z(chunk)) > MAX_COORDINATE)
                        throw new IllegalStateException("chunk outside holder bounds");
                    holder = new MutableHolder(++serial,level);
                } else holder.level = level;
                active.put(chunk,holder);
                near.set(chunk,level);
                modified = true;
            }
            if (holder != null) changed.add(chunk);
        }

        void updateFuture(long chunk) {
            var holder = active.get(chunk);
            // The loading graph can assign temporary levels while propagating. Only the
            // published transition to the holder's futures can start a new demand.
            if (holder.previous > MAX_LOADED && holder.level <= MAX_LOADED) holder.startsEpoch++;
            if (holder.previous > LIGHT_BORDER && holder.level <= LIGHT_BORDER) holder.borderEpoch++;
            if (holder.previous > FULL_LEVEL && holder.level <= FULL_LEVEL) holder.fullEpoch = ++demandEpoch;
            if (holder.previous > BLOCK_LEVEL && holder.level <= BLOCK_LEVEL) {
                holder.blockEpoch = ++demandEpoch;
                blockOrder.add(chunk);
            } else if (holder.previous <= BLOCK_LEVEL && holder.level > BLOCK_LEVEL) blockOrder.remove(chunk);
            boolean was = holder.previous <= ENTITY_LEVEL, now = holder.level <= ENTITY_LEVEL;
            if (!was && now) {
                if (holder.readiness != EntityReadiness.UNLOADED)
                    throw new IllegalStateException("holder already ticks entities while entering ticking range");
                holder.readiness = EntityReadiness.WAITING;
                waitingOrder.add(chunk);
                entityDemand.changed(chunk,true);
            } else if (was && !now) {
                waitingOrder.remove(chunk);
                waiters(holder,chunk,MainKind.RELEASE);
                holder.readiness = EntityReadiness.UNLOADED;
                entityDemand.changed(chunk,false);
            }
            holder.previous = holder.level;
        }
    }

    private static final class RadiusLevels implements ChunkLevelTracker.LevelStore {
        final ChunkTickTable values = new ChunkTickTable();
        final NearChunkLevels near = new NearChunkLevels();
        final ChunkTickTable changed;
        final int maximum, absent;
        LongConsumer enteredBlockTicking;
        RadiusLevels(int maximum,int absent,boolean noteChanges) {
            this.maximum = maximum;
            this.absent = absent;
            this.changed = noteChanges ? new ChunkTickTable() : null;
        }
        @Override public int level(long chunk) {
            int cached=near.get(chunk);
            if(cached>=0)return cached;
            if(cached==NearChunkLevels.NONE)return absent;
            Long value = values.get(chunk);
            return value == null ? absent : value.intValue();
        }
        @Override public void setLevel(long chunk,int value) {
            int old = level(chunk);
            if (value > maximum) {
                values.remove(chunk);
                near.remove(chunk);
            } else {
                values.put(chunk,(long)value);
                near.set(chunk,value);
            }
            if (changed != null) changed.putIfAbsent(chunk,(long)old);
            // Native Simulated::set_level records each entry across level 32.
            if(enteredBlockTicking!=null&&old>BLOCK_LEVEL&&value<=BLOCK_LEVEL)
                enteredBlockTicking.accept(chunk);
        }
    }

    private enum JobKind { RESORT, RELEASE, SUBMIT, POLL }
    private record Job(JobKind kind,long chunk,int level,boolean clear,boolean removeTicket) {}
    private enum MainKind { HAND, CHECK, REMOVE, RELEASE, FREE }
    private record MainTask(MainKind kind,long chunk,boolean last) {}
    private record Queued(long chunk,int count) {}

    private static final class Dispatcher {
        final List<ArrayDeque<Job>> jobs = new ArrayList<>(4);
        final List<LinkedHashMap<Long,Integer>> queue = new ArrayList<>(QUEUE_LEVELS);
        final ChunkTickTable executing = new ChunkTickTable();
        final HashSet<Long> priorityChunks = new HashSet<>();
        boolean sleeping = true;
        int top = QUEUE_LEVELS, max = 4;

        Dispatcher() {
            for (int i=0;i<4;i++) jobs.add(new ArrayDeque<>());
            for (int i=0;i<QUEUE_LEVELS;i++) queue.add(new LinkedHashMap<>());
        }
        void schedule(JobKind kind,long chunk,int level,boolean clear,boolean remove) {
            jobs.get(kind.ordinal()).addLast(new Job(kind,chunk,level,clear,remove));
        }
        Job next() {
            for (var lane:jobs) if (!lane.isEmpty()) return lane.removeFirst();
            return null;
        }
        void wake() {
            if (sleeping) {
                sleeping = false;
                schedule(JobKind.POLL,0,0,false,false);
            }
        }
        void skipEmpty() {
            while (top<QUEUE_LEVELS && queue.get(top).isEmpty()) top++;
        }
        void add(long chunk,int level,int count) {
            queue.get(level).merge(chunk,count,Integer::sum);
            top = Math.min(top,level);
        }
        void resort(int old,long chunk,int next) {
            if (old >= QUEUE_LEVELS) return;
            var count = queue.get(old).remove(chunk);
            if (old==top) skipEmpty();
            if (count != null) add(chunk,next,count);
        }
        void release(long chunk,boolean clear) {
            if (clear) for (var level:queue) level.remove(chunk);
            skipEmpty();
        }
        Queued pop() {
            if (top>=QUEUE_LEVELS) return null;
            if (!priorityChunks.isEmpty()) {
                for (int i=top;i<QUEUE_LEVELS;i++) {
                    var entries=queue.get(i).entrySet().iterator();
                    while (entries.hasNext()) {
                        var entry=entries.next();
                        if (!priorityChunks.contains(entry.getKey())) continue;
                        var value=new Queued(entry.getKey(),entry.getValue());
                        entries.remove();
                        skipEmpty();
                        return value;
                    }
                }
            }
            var first = queue.get(top).pollFirstEntry();
            skipEmpty();
            return new Queued(first.getKey(),first.getValue());
        }
    }

    private final Holders holders = new Holders();
    private final EntityDemandListener entityDemand;
    private final RadiusLevels simulated = new RadiusLevels(NOT_SIMULATED-1,NOT_SIMULATED,false),
            natural = new RadiusLevels(SPAWN_RADIUS,SPAWN_RADIUS+2,false),
            playerLevels = new RadiusLevels(PLAYER_RADIUS,PLAYER_RADIUS+2,true);
    private final ChunkLevelTracker loadingGraph = new ChunkLevelTracker(MAX_LOADED+2),
            simulationGraph = new ChunkLevelTracker(NOT_SIMULATED+1),
            spawnGraph = new ChunkLevelTracker(SPAWN_RADIUS+2),
            playerGraph = new ChunkLevelTracker(PLAYER_RADIUS+2);
    private final Map<Long,HashSet<Integer>> players = new HashMap<>();
    private final ChunkTickTable queueLevels = new ChunkTickTable(), releasing = new ChunkTickTable();
    private final Dispatcher dispatcher = new Dispatcher();
    private final ArrayDeque<MainTask> main = new ArrayDeque<>();
    private final ArrayList<Long> heldReleases = new ArrayList<>();
    private boolean holdReleases;

    private int viewRange = 0, simulationRange = 10;
    private long simulationGeneration=1;
    private final ChunkTickets tickets = new ChunkTickets((simulation,chunk,level,decreased) -> {
        if (simulation) simulationGraph.update(chunk,level,decreased,simulated);
        else loadingGraph.update(chunk,level,decreased,holders);
    });

    public ChunkDistanceManager(){this((chunk,demanded)->{});}
    public ChunkDistanceManager(EntityDemandListener listener){this(listener,null);}
    public ChunkDistanceManager(EntityDemandListener listener,LongConsumer enteredBlockTicking){
        entityDemand=Objects.requireNonNull(listener);
        simulated.enteredBlockTicking=enteredBlockTicking;
    }

    public boolean hasActivePregen(){return tickets.hasActivePregen();}
    public boolean addTicket(long chunk,Ticket ticket) { return tickets.add(chunk,ticket); }
    public boolean removeTicket(long chunk,Type type,int level) { return tickets.remove(chunk,type,level); }

    public void addPlayer(long chunk,int id) {
        players.computeIfAbsent(chunk,k -> new HashSet<>()).add(id);
        spawnGraph.update(chunk,0,true,natural);
        playerGraph.update(chunk,0,true,playerLevels);
        addTicket(chunk,new Ticket(Type.PLAYER_SIMULATION,simulationTicketLevel()));
    }
    public void removePlayer(long chunk,int id) {
        var population = players.get(chunk);
        if (population == null) throw new IllegalStateException("no player added at chunk");
        population.remove(id);
        if (!population.isEmpty()) return;
        players.remove(chunk);
        spawnGraph.update(chunk,Integer.MAX_VALUE,false,natural);
        playerGraph.update(chunk,Integer.MAX_VALUE,false,playerLevels);
        removeTicket(chunk,Type.PLAYER_SIMULATION,simulationTicketLevel());
    }
    public void viewDistance(int value) {
        int range = Math.min(value,PLAYER_RADIUS);
        for (var old:playerLevels.values.entrySet()) crossing(old.getKey(),old.getValue()<=viewRange,old.getValue()<=range);
        viewRange = range;
    }
    public void simulationDistance(int value) {
        if (value == simulationRange) return;
        simulationRange = value;
        tickets.replaceLevel(simulationTicketLevel(),Type.PLAYER_SIMULATION);
        simulationGeneration=Math.incrementExact(simulationGeneration);
    }
    /** The explicit simulation-distance setting generation, separate from
     * positive range-entry notifications and holder/body readiness. */
    public long simulationGeneration(){return simulationGeneration;}
    private int simulationTicketLevel() { return Math.max(ENTITY_LEVEL-simulationRange,0); }
    private int playerSource(long chunk) { return players.containsKey(chunk) ? 0 : Integer.MAX_VALUE; }

    public int spawnCount() {
        spawnGraph.runUpdates(Integer.MAX_VALUE,natural,this::playerSource);
        return natural.values.size();
    }
    /** The natural-spawn counter's settled fastutil table order (D315), not
     * simulation/holder order or sorted coordinate order. */
    public List<Long> spawnCandidates() {
        spawnGraph.runUpdates(Integer.MAX_VALUE,natural,this::playerSource);
        return List.copyOf(natural.values.keySet());
    }
    public Proximity nearby(long chunk) {
        spawnGraph.runUpdates(Integer.MAX_VALUE,natural,this::playerSource);
        int distance = natural.level(chunk);
        return distance<=5 ? Proximity.YES : distance>SPAWN_RADIUS ? Proximity.NO : Proximity.CHECK;
    }
    public int loadingLevel(long chunk) { return holders.level(chunk); }
    /** Distance from the nearest player ticket, after the distance pass settles. */
    public int playerDistance(long chunk) { return playerLevels.level(chunk); }
    public int simulationLevel(long chunk) { return simulated.level(chunk); }
    /** Native entity-ticking-range table traversal, not loaded/listed entity bodies. */
    public List<Long> entityTickingRangeOrder(){
        return simulated.values.entrySet().stream().filter(e->e.getValue()<=ENTITY_LEVEL).map(Map.Entry::getKey).toList();
    }

    /** The proto holder survives stronger demands; after crossing outside level 44
     * even a reused holder must not accept a worker from its previous starts epoch. */
    public Optional<Demand> startsDemand(long chunk){
        if(holders.level(chunk)>MAX_LOADED)return Optional.empty();
        var holder=holders.active.get(chunk);
        return holder.startsEpoch==0?Optional.empty():Optional.of(new Demand(holder.serial,holder.startsEpoch));
    }

    /** The same decorated demand survives the transition from the light border to FULL. */
    public Optional<Demand> borderDemand(long chunk) {
        if (holders.level(chunk) > LIGHT_BORDER) return Optional.empty();
        var holder = holders.active.get(chunk);
        return Optional.of(new Demand(holder.serial, holder.borderEpoch));
    }

    /** The current uninterrupted full-chunk demand, not a claim that its body has arrived. */
    public Optional<Demand> fullDemand(long chunk) {
        if (holders.level(chunk) > FULL_LEVEL) return Optional.empty();
        var holder = holders.active.get(chunk);
        return Optional.of(new Demand(holder.serial, holder.fullEpoch));
    }

    /** A fresh demand after crossing back to 32, even when the FULL demand was never lost. */
    public Optional<Demand> tickingDemand(long chunk) {
        if (holders.level(chunk) > BLOCK_LEVEL) return Optional.empty();
        var holder = holders.active.get(chunk);
        return Optional.of(new Demand(holder.serial, holder.blockEpoch));
    }

    /** Existing actual table, detached terminal data only. */
    public Optional<ChunkTickets.ClosingPersistentSnapshot> ordinaryClosingPersistentSnapshot(){
        return tickets.ordinaryClosingPersistentSnapshot();
    }

    public Map<Long,Long> portalTicketTimers() {
        var out=new LinkedHashMap<Long,Long>();
        for(long key:tickets.chunks(false))for(var ticket:tickets.tickets(key,false)){
            if(ticket.type()==Type.PORTAL&&ticket.level()==FULL_LEVEL-3)out.put(key,ticket.ticksLeft());
        }
        return java.util.Collections.unmodifiableMap(out);
    }

    /** Age the active timers before applying their changes to the dimension's distance graph. */
    public boolean ageTickets(LongPredicate mayExpire) {
        if(!tickets.hasTimedTickets())return false;
        tickets.purge(Objects.requireNonNull(mayExpire));
        return true;
    }

    /** Begin the level's distance pass; frozen simulation updates holders but does not age tickets. */
    public boolean beginTicketPass(boolean runsNormally, LongPredicate mayExpire) {
        if (runsNormally) tickets.purge(Objects.requireNonNull(mayExpire));
        return update();
    }

    public boolean update() {
        spawnGraph.runUpdates(Integer.MAX_VALUE,natural,this::playerSource);
        simulationGraph.runUpdates(Integer.MAX_VALUE,simulated,k -> tickets.level(k,true));
        runPlayerUpdates();
        boolean loadingChanged = loadingGraph.runUpdates(Integer.MAX_VALUE,holders,k -> tickets.level(k,false)) != Integer.MAX_VALUE;
        if (!holders.changed.isEmpty()) {
            while (!holders.changed.isEmpty()) holders.updateFuture(holders.changed.removeFirst());
            return true;
        }
        if (!releasing.isEmpty()) {
            for (long key:releasing.keySet()) {
                if (tickets.tickets(key,false).stream().noneMatch(ticket -> ticket.type()==Type.PLAYER_LOADING)) continue;
                var holder = holders.active.get(key);
                if (holder == null) throw new IllegalStateException("chunk with player loading ticket has no holder");
                if (holder.readiness == EntityReadiness.WAITING) holder.waiting++;
                else append(MainKind.FREE,key);
            }
            releasing.clear();
        }
        return loadingChanged;
    }
    private void runPlayerUpdates() {
        playerGraph.runUpdates(Integer.MAX_VALUE,playerLevels,this::playerSource);
        for (var changed:playerLevels.changed.entrySet()) {
            long key=changed.getKey();
            int old=changed.getValue().intValue(), next=playerLevels.level(key);
            dispatcher.schedule(JobKind.RESORT,key,next,false,false);
            crossing(key,old<=viewRange,next<=viewRange);
        }
        playerLevels.changed.clear();
    }
    private void crossing(long key,boolean before,boolean after) {
        if (before == after) return;
        dispatcher.schedule(after ? JobKind.SUBMIT : JobKind.RELEASE,key,0,!after,!after);
    }
    private int queueLevel(long chunk) {
        Long found = queueLevels.get(chunk);
        return found == null ? PLAYER_RADIUS+2 : found.intValue();
    }

    public boolean dispatch() {
        var job = dispatcher.next();
        if (job == null) return false;
        long key = job.chunk;
        switch (job.kind) {
            case RESORT -> {
                int old = queueLevel(key);
                if (job.level != old) {
                    dispatcher.resort(old,key,job.level);
                    if (job.level >= PLAYER_RADIUS+2) queueLevels.remove(key);
                    else queueLevels.put(key,(long)job.level);
                }
            }
            case RELEASE -> {
                dispatcher.release(key,job.clear);
                dispatcher.executing.remove(key);
                dispatcher.wake();
                if (job.removeTicket) append(MainKind.REMOVE,key);
            }
            case SUBMIT -> {
                dispatcher.add(key,queueLevel(key),1);
                dispatcher.wake();
            }
            case POLL -> {
                var next = dispatcher.executing.size()<dispatcher.max ? dispatcher.pop() : null;
                if (next == null) dispatcher.sleeping = true;
                else {
                    dispatcher.executing.put(next.chunk,0L);
                    for (int i=0;i<next.count;i++)
                        main.addLast(new MainTask(MainKind.HAND,next.chunk,i==next.count-1));
                }
            }
        }
        return true;
    }

    public boolean main() {
        var task = main.pollFirst();
        if (task == null) return false;
        long key = task.chunk;
        switch (task.kind) {
            case HAND -> {
                append(MainKind.CHECK,key);
                if (task.last) dispatcher.schedule(JobKind.POLL,0,0,false,false);
            }
            case CHECK -> {
                if (playerLevels.level(key)<=viewRange) {
                    addTicket(key,new Ticket(Type.PLAYER_LOADING,ENTITY_LEVEL));
                    releasing.put(key,0L);
                } else dispatcher.schedule(JobKind.RELEASE,key,0,false,false);
            }
            case REMOVE -> removeTicket(key,Type.PLAYER_LOADING,ENTITY_LEVEL);
            case RELEASE -> {
                if (holdReleases) heldReleases.add(key);
                else dispatcher.schedule(JobKind.RELEASE,key,0,false,false);
            }
            case FREE -> dispatcher.schedule(JobKind.RELEASE,key,0,false,false);
        }
        return true;
    }
    private void append(MainKind kind,long key) { main.addLast(new MainTask(kind,key,false)); }
    private void waiters(MutableHolder holder,long key,MainKind kind) {
        for (int i=0;i<holder.waiting;i++) append(kind,key);
        holder.waiting = 0;
    }

    public boolean markEntityReady(long chunk,boolean releaseImmediately) {
        var holder = holders.active.get(chunk);
        if (holder == null) holder = holders.pending.get(chunk);
        if (holder == null || holder.readiness != EntityReadiness.WAITING) return false;
        waiters(holder,chunk,releaseImmediately ? MainKind.FREE : MainKind.RELEASE);
        holder.readiness = EntityReadiness.READY;
        holders.waitingOrder.remove(chunk);
        return true;
    }
    public void holdReleases(boolean hold) { holdReleases = hold; }
    public boolean releasesHeld(){return !heldReleases.isEmpty();}
    /** The actual throttler queue level, not the settled player distance estimate. */
    public int queuedPlayerLevel(long chunk){return queueLevel(chunk);}
    public void flushHeldReleases() {
        for (long key:heldReleases) dispatcher.schedule(JobKind.RELEASE,key,0,false,false);
        heldReleases.clear();
    }
    public void prioritizeInDirection(List<Long> chunks) {
        dispatcher.priorityChunks.clear();
        dispatcher.priorityChunks.addAll(chunks);
    }
    public void maxExecuting(int value) { dispatcher.max = Math.max(1,value); }

    public boolean promote() {
        if (!holders.modified) return false;
        holders.modified = false;
        return true;
    }
    public List<Long> dropUnloaded() {
        var moved = new ArrayList<Long>();
        var iter = holders.dropping.keySet().iterator();
        while (iter.hasNext()) {
            long chunk = iter.next();
            iter.remove();
            var holder = holders.active.remove(chunk);
            if (holder == null) continue;
            holders.near.remove(chunk);
            holders.pending.put(chunk,holder);
            holders.modified = true;
            holders.unloads.addLast(new Unload(chunk,holder.serial));
            moved.add(chunk);
        }
        return moved;
    }
    public boolean unload() {
        var unload = holders.unloads.pollFirst();
        if (unload == null) {
            releaseIdleLevelCaches();
            return false;
        }
        var holder = holders.pending.get(unload.chunk);
        if (holder != null && holder.serial == unload.serial) holders.pending.remove(unload.chunk);
        return true;
    }

    /** Called after the actual owner has drained unloads, not after mere ticket withdrawal.
     * Mirrors the NearLevels part of native DistanceManager.shrink_idle. */
    private void releaseIdleLevelCaches() {
        if (!holders.active.isEmpty() || !holders.pending.isEmpty()) return;
        holders.near.releaseEmpty();
        if (simulated.values.isEmpty()) simulated.near.releaseEmpty();
        if (natural.values.isEmpty()) natural.near.releaseEmpty();
        if (playerLevels.values.isEmpty()) playerLevels.near.releaseEmpty();
    }

    /** Snapshot in original holder-future registration order for the level's readiness pass. */
    public List<Long> waitingChunks() { return List.copyOf(holders.waitingOrder); }
    public List<Long> blockDemandOrder() { return List.copyOf(holders.blockOrder); }
    public List<Long> activeChunks() { return List.copyOf(holders.active.keySet()); }
    public Holder holder(long chunk) {
        var holder=holders.active.get(chunk);
        return holder==null ? null : holder.snapshot();
    }
    List<Long> pendingChunks() { return List.copyOf(holders.pending.keySet()); }
    Holder pendingHolder(long chunk) { return holders.pending.get(chunk).snapshot(); }
    List<Long> droppingChunks() { return List.copyOf(holders.dropping.keySet()); }
    int unloadCount() { return holders.unloads.size(); }
    boolean modified() { return holders.modified; }
    List<Long> releasingChunks() { return List.copyOf(releasing.keySet()); }
    List<Long> executingChunks() { return List.copyOf(dispatcher.executing.keySet()); }
    boolean sleeping() { return dispatcher.sleeping; }
    int queueTop() { return dispatcher.top; }
    Map<Long,Integer> queuedAt(int level) { return dispatcher.queue.get(level); }
    List<Integer> jobCounts() { return dispatcher.jobs.stream().map(ArrayDeque::size).toList(); }
    List<Long> ticketChunks() { return tickets.chunks(false); }
    /** Snapshot of a chunk's active tickets in insertion order. */
    public List<Ticket> ticketsAt(long chunk) { return tickets.tickets(chunk,false); }
    /** Simulation anchors for the region layout at the owner barrier. */
    public List<calcite.runtime.RegionLayout.Ticket> regionAnchors(int dimension) {
        return tickets.anchors(dimension);
    }
    Map<Long,Long> simulationLevels() { return simulated.values; }
    Map<Long,Long> spawnLevels() { return natural.values; }
    Map<Long,Long> playerLevels() { return playerLevels.values; }
    Map<Long,Long> queueLevels() { return queueLevels; }
    int viewDistance() { return viewRange; }
    int simulationDistance() { return simulationRange; }

    String debug() {
        var members = new ArrayList<String>();
        var order = executingChunks();
        if (!order.isEmpty() && order.getFirst()==0L) members.add("0:[0, 0]");
        for (long key:order.reversed()) if (key != 0)
            members.add(key+":["+x(key)+", "+z(key)+"]");
        return "player ticket throttler=["+String.join(",",members)+"], s="+dispatcher.sleeping;
    }

    static long chunk(int x,int z) { return (long)z<<32 | Integer.toUnsignedLong(x); }
    private static int x(long chunk) { return (int)chunk; }
    private static int z(long chunk) { return (int)(chunk>>>32); }
}
