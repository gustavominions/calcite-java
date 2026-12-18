package calcite.runtime;

/** Port of server/threads.calx. The JVM accounts for Linux cgroup limits in availableProcessors(). */
public record ThreadBudget(int cpus, int generators, int io, int codec, int pool) {
    public static final int MAX_IO_WORKERS=10, MAX_BULK_IO_WORKERS=16;
    public static ThreadBudget plan(int cpus, int chunkWorkers) {
        int budget=Math.max(1,cpus);
        int codec=budget>2?budget-1:1;
        int gen=chunkWorkers>0?chunkWorkers:codec;
        return new ThreadBudget(budget,gen,Math.min(gen,MAX_BULK_IO_WORKERS),codec,budget);
    }
    public static ThreadBudget here(int chunkWorkers) {return plan(Runtime.getRuntime().availableProcessors(),chunkWorkers);}
    public int readers(){return Math.min(io,MAX_IO_WORKERS);}
    public int stopSavers(){return Math.min(Math.max(cpus,io),MAX_BULK_IO_WORKERS);}
}
