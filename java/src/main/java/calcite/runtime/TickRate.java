package calcite.runtime;

import java.util.Locale;

/** Thread-safe port of server/tick_rate.calx; elapsed times use modular nanoTime differences. */
public final class TickRate {
    public enum Sprinting { NOW, WAITS, DONE }
    public record Report(int ticksPerSecond, String millisecondsPerTick) {}
    public record Snapshot(float rate, boolean frozen, int stepsRemaining) {}
    record Work(float rate,boolean frozen,boolean sprinting,long target,long average,long p50,long p95,long p99) {}
    private float rate = 20;
    private long nanos = 50_000_000;
    private boolean frozen, frozenBefore, runs = true;
    private int toRun;
    private long freezeRevision;
    private long sprintLeft, sprintGiven, sprintBegan, sprintSpent, generation;
    private Report completedSprint;
    private final long[] work=new long[100];
    private long workSum;
    private int nextSample,sampleCount;

    synchronized void recordWork(long elapsed) {
        workSum+=elapsed-work[nextSample];
        work[nextSample]=elapsed;
        nextSample=(nextSample+1)%work.length;
        if(sampleCount<work.length)sampleCount++;
    }

    synchronized Work work() {
        long[] sorted=work.clone();
        java.util.Arrays.sort(sorted);
        return new Work(rate,frozen,sprinting(),nanos,averageWorkNanos(false),
                sorted[50],sorted[95],sorted[99]);
    }

    /** The finishing tick counts toward the average before its elapsed work is known. */
    private long averageWorkNanos(boolean finishingTick) {
        return Long.divideUnsigned(workSum,Math.clamp(sampleCount+(finishingTick?1:0),1,work.length));
    }

    public synchronized int autosaveInterval(boolean finishingTick) {
        float perSecond=sprinting()?1_000_000_000f/(float)(averageWorkNanos(finishingTick)+1):rate;
        return Math.max(100,(int)(perSecond*300f));
    }

    public synchronized void setRate(float value) {
        rate = value > 1f ? value : 1f;
        nanos = (long)(1_000_000_000.0 / rate);
    }
    /** Capture the target rate, freeze flag and remaining steps from one owner state. */
    public synchronized Snapshot snapshot() { return new Snapshot(rate, frozen, toRun); }
    public synchronized float rate() { return rate; }
    public synchronized long nanos() { return nanos; }
    public synchronized float millisPerTick() { return (float)nanos / 1_000_000f; }
    public synchronized void setFrozen(boolean value) { frozen = value; freezeRevision++; }
    public synchronized long freezeRevision(){return freezeRevision;}
    public synchronized boolean frozen() { return frozen; }
    public synchronized boolean runs() { return runs; }
    public synchronized void tick() {
        runs = !frozen || toRun > 0;
        if (toRun > 0) toRun--;
    }
    public synchronized boolean step(int ticks) {
        if (!frozen) return false;
        toRun = ticks;
        return true;
    }
    public synchronized boolean stepping() { return toRun > 0; }
    public synchronized boolean stopStepping() {
        if (!stepping()) return false;
        toRun = 0;
        return true;
    }
    public synchronized boolean sprinting() { return sprintGiven > 0; }
    synchronized boolean sprintHasWork() { return sprintLeft>0; }
    synchronized void completeTimedSprint(){completedSprint=finishSprint();}
    synchronized Report takeCompletedSprint(){
        var report=completedSprint;
        completedSprint=null;
        return report;
    }
    public synchronized long generation() { return generation; }
    public synchronized boolean sprint(int ticks) {
        boolean wasGoing = sprintLeft > 0;
        sprintSpent = 0;
        sprintLeft = sprintGiven = ticks;
        generation++;
        frozenBefore = frozen;
        frozen = false;
        return wasGoing;
    }
    public synchronized Sprinting sprintTick(long now) {
        if (!runs) return Sprinting.WAITS;
        if (sprintLeft <= 0) return Sprinting.DONE;
        sprintBegan = now;
        sprintLeft--;
        return Sprinting.NOW;
    }
    public synchronized void endTickWork(long now) { sprintSpent += now - sprintBegan; }
    public synchronized Report finishSprint() {
        long done = sprintGiven - sprintLeft;
        double millis = Math.max(1, sprintSpent) / 1_000_000.0;
        int tps = (int)(1000.0 * done / millis);
        var report = new Report(tps, String.format(Locale.ROOT, "%.2f", done == 0 ? millisPerTick() : millis / done));
        sprintGiven = sprintLeft = sprintSpent = 0;
        frozen = frozenBefore;
        return report;
    }
}
