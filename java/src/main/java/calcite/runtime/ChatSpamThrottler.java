package calcite.runtime;

/** Per-player chat rate counter, advanced once per server tick. */
public final class ChatSpamThrottler {
    private static final int STEP = 20;
    private final int threshold;
    private int count;

    /** Create the counter for the configured number of seconds. */
    public ChatSpamThrottler(int seconds) {
        threshold = seconds * 20;
    }

    /** Create the default ten-second counter. */
    public ChatSpamThrottler() {
        this(10);
    }

    /** Advance the counter by one tick. */
    public void tick() {
        if (count > 0) count--;
    }

    /** Count a processed chat message and report whether it remains below the threshold. */
    public boolean recordMessage() {
        count += STEP;
        return threshold <= 0 || count < threshold;
    }
}
