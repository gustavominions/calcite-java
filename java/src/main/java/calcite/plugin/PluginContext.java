package calcite.plugin;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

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

    /** Permission defaults use the calcite_v1 values 0 through 5. Registration is load-only. */
    int registerPermission(String node, int defaultLevel);
    int registerPermissionNamespace(String prefix, int defaultLevel);
    /** Resolves the player's operator level and provider answer from the host. */
    boolean hasPermission(UUID player, String node);

    PluginEvent currentEvent();
    void setCancelled(boolean cancelled);
    void replaceField(String name, byte[] bytes);

    Optional<byte[]> read(PluginDataKey key);
    void write(PluginDataKey key, byte[] bytes);
    void remove(PluginDataKey key);
}
