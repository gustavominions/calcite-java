package calcite.runtime;

import java.util.function.Consumer;

/** The deadline and overload window from calcite.calx and server/log.calx. */
final class TickPacing {
    private long next, lastWarning, windowStart, ticks,lastDone;
    private boolean warned;

    TickPacing(long firstDeadline) {
        next = windowStart = lastDone = firstDeadline;
    }

    long deadline() { return next; }

    void start(long now, long step, boolean sprint, Consumer<TickLoop.OverloadWarning> overload) {
        if (sprint) {
            next = now;
            lastDone=now;
            reset(now);
            return;
        }
        long behind = now - next;
        if (step > 0 && behind > 1_000_000_000L + 20 * step
                && (!warned || next - lastWarning >= 10_000_000_000L + 100 * step)) {
            long skipped = behind / step;
            long window = Math.max(0, now - windowStart);
            // Native timing attribution excludes a pause after the last completed turn.
            long blamed=Math.max(0,now-lastDone)>behind/2?0:ticks;
            long seconds = blamed > 0 ? (window + 500_000_000) / 1_000_000_000 : 0;
            long average = blamed > 0 ? (window / blamed + 500_000) / 1_000_000 : 0;
            next += skipped * step;
            reset(now);
            overload.accept(new TickLoop.OverloadWarning(behind / 1_000_000, skipped, seconds, average, blamed));
        }
        next += step;
    }

    void done(long now, long step) {
        lastDone=now;
        if (step == 0) {
            reset(now);
        } else if (now - next <= 0) {
            windowStart = next;
            ticks = 0;
        } else {
            ticks++;
        }
    }

    private void reset(long now) {
        lastWarning = next;
        warned = true;
        windowStart = now;
        ticks = 0;
    }
}
