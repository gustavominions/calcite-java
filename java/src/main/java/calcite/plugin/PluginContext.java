package calcite.plugin;

import java.io.IOException;
import java.util.Optional;

public interface PluginContext {
    enum Phase { LOAD, EVENT, TASK, UNLOAD }
    enum Priority { EARLY, NORMAL, LATE, OBSERVE }

    @FunctionalInterface
    interface Handler {
        void invoke(PluginContext context) throws Exception;
    }

    String pluginId();
    Phase phase();
    PluginEvent.Scope scope();
    long tick();

    void log(String message);

    /** Only available during load and when the plugin requested events. */
    void subscribe(String eventName, Priority priority, Handler handler);

    /** Semantic subset of the upstream global task service. A zero delay means next tick. */
    long schedule(long delay, long period, Handler handler);
    boolean cancelTask(long task);

    PluginEvent currentEvent();
    void setCancelled(boolean cancelled);
    void replaceField(String name, byte[] bytes);

    Optional<byte[]> read(PluginDataKey key);
    void write(PluginDataKey key, byte[] bytes);
    void remove(PluginDataKey key);
}
