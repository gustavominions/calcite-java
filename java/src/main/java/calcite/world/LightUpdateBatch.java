package calcite.world;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Serial light-task admission with the threaded engine's 1,000-task run boundary.
 * The owner supplies each task as it is handed to the light engine and consumes
 * each publication, including publications made partway through a larger read.
 * This class does not start a thread. Its owner must serialize calls.
 */
public final class LightUpdateBatch {
    public static final int TASKS_PER_RUN = 1000;

    private final WorldLighting lighting;
    private final Consumer<WorldLighting.Run> publication;
    private int tasks;

    public LightUpdateBatch(WorldLighting lighting, Consumer<WorldLighting.Run> publication) {
        this.lighting = Objects.requireNonNull(lighting, "lighting");
        this.publication = Objects.requireNonNull(publication, "publication");
    }

    /** Hand over one task. The task that reaches the boundary runs before the drain. */
    public void addTask(Runnable task) {
        Objects.requireNonNull(task, "task").run();
        if (++tasks == TASKS_PER_RUN) runBatch();
    }

    /** End the owner's step, draining remaining work and resetting the task count. */
    public void finishStep() {
        tasks = 0;
        if (lighting.hasLightWork()) publication.accept(lighting.runLightUpdates());
    }

    private void runBatch() {
        var result = lighting.runLightUpdates();
        tasks = 0;
        publication.accept(result);
    }
}
