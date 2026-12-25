package calcite.config;

import java.util.Objects;
import java.util.Optional;

/** D2619 calcite.properties vocabulary. This port is CPU-only; a requested mode
 * is not evidence a graphics card has passed the native correctness checks. */
public record GpuWorldgenSettings(Mode mode,String device) {
    public enum Mode { OFF, PREGEN, ALWAYS }
    public GpuWorldgenSettings {
        Objects.requireNonNull(mode);
        Objects.requireNonNull(device);
    }

    public static GpuWorldgenSettings load(OrderedProperties properties) {
        String value=properties.get("gpu-worldgen");
        var mode=switch(value==null?"":value){
            case "pregen" -> Mode.PREGEN;
            case "always" -> Mode.ALWAYS;
            default -> Mode.OFF;
        };
        String device=properties.get("gpu-worldgen-device");
        return new GpuWorldgenSettings(mode,device==null?"":device);
    }

    /** Requested use only, with the native pregen/always distinction. */
    public boolean requestsCard(boolean pregenerating) {
        return mode==Mode.ALWAYS||(mode==Mode.PREGEN&&pregenerating);
    }

    /** Report once at server startup, not per dimension or per chunk.
     * No GPU service or helper is installed in the Java runtime yet. */
    public Optional<String> cpuFallbackNotice() {
        return switch(mode){
            case OFF -> Optional.empty();
            case PREGEN -> Optional.of("GPU chunk generation is unavailable in this Java port (gpu-worldgen=pregen). Chunks are generated on the CPU.");
            case ALWAYS -> Optional.of("GPU chunk generation is unavailable in this Java port (gpu-worldgen=always). Chunks are generated on the CPU.");
        };
    }
}
