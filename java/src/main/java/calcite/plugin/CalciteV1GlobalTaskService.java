package calcite.plugin;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Opt-in global task ABI binding. The host owns tick advancement and dispatches returned firing
 * descriptions to its plugin backend. Player, entity and chunk owners are outside this binding.
 */
public final class CalciteV1GlobalTaskService {
    private final CalciteV1GlobalTasks tasks;

    public CalciteV1GlobalTaskService(int perPluginLimit) {
        tasks = new CalciteV1GlobalTasks(perPluginLimit);
    }

    public Loan begin(CalciteV1.Invocation invocation, String plugin, long tick, byte[] input) {
        Objects.requireNonNull(invocation);
        Objects.requireNonNull(input);
        if (plugin == null || !plugin.matches("[a-z][a-z0-9_-]{0,63}")
                || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin ID");
        var batch = tasks.begin(plugin, tick);
        try { return new Loan(invocation, plugin, input, batch); }
        catch (RuntimeException | Error failure) { batch.close(); throw failure; }
    }

    public List<Long> ready(long tick) { return tasks.ready(tick); }
    public Optional<CalciteV1GlobalTasks.Firing> takeDue(long tick, long id) { return tasks.takeDue(tick, id); }
    Optional<CalciteV1GlobalTasks.Firing> takeDue(long tick,long id,java.util.function.Predicate<String> canEnter){
        return tasks.takeDue(tick,id,canEnter);
    }
    public void forgetPlugin(String plugin) { tasks.forgetPlugin(plugin); }

    /** Successful callback completion publishes task changes. Closing otherwise rolls them back. */
    public static final class Loan implements AutoCloseable {
        private final CalciteV1GlobalTasks.Batch batch;
        private final CalciteV1Core core;
        private final CalciteV1Core.TaskRecords records;
        private boolean live = true;

        private Loan(CalciteV1.Invocation invocation, String plugin, byte[] input, CalciteV1GlobalTasks.Batch batch) {
            this.batch = batch;
            records = new CalciteV1Core.TaskRecords() {
                @Override public CalciteV1Core.ScheduledTask schedule(int owner, long key, int delay, int period,
                        int callback, byte[] memory, long pointer, long length) {
                    if (owner != 0) return new CalciteV1Core.ScheduledTask(CalciteV1.UNSUPPORTED, 0);
                    if (length > CalciteV1GlobalTasks.MAX_CAPTURE_BYTES)
                        return new CalciteV1Core.ScheduledTask(-1, 0);
                    byte[] captures = length == 0 ? new byte[0]
                            : Arrays.copyOfRange(memory, (int) pointer, (int) (pointer + length));
                    var reserved = batch.schedule(delay, period, callback, captures);
                    long handle = reserved.status() < 0 ? 0
                            : CalciteV1.Handle.make(7, reserved.id(), 1).raw();
                    return new CalciteV1Core.ScheduledTask(reserved.status(), handle);
                }

                @Override public int cancel(CalciteV1.Handle task) {
                    if (task.generation() != 1) return -3;
                    int result = batch.cancel(task.index());
                    return result == -9 ? -3 : result;
                }
            };
            core = CalciteV1Core.taskLoan(invocation, plugin, input, records);
        }

        CalciteV1Core.TaskRecords records() {
            if (!live) throw new IllegalStateException("task loan expired");
            return records;
        }

        public int dispatch(int id, CalciteV1.ContextToken token, byte[] memory, long... args) {
            if (!live) return CalciteV1.STALE_CONTEXT;
            return core.dispatch(id, token, memory, args);
        }

        public void finish(boolean success) {
            if (!live) throw new IllegalStateException("task loan expired");
            if (success) batch.accept(); else batch.close();
            core.close();
            live = false;
        }

        @Override public void close() { if (live) finish(false); }
    }
}
