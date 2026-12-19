package calcite.world;

import java.util.Map;

/** A valid density expression that the stock seeded compiler rejects. */
final class DensityCompileRejection extends IllegalArgumentException {
    private static final long serialVersionUID=1L;
    private final String kind;
    DensityCompileRejection(String kind,String message) {
        super(message);
        this.kind=kind;
    }
    Map<String,Object> output() {
        return Map.of("exception",kind,"error",getMessage());
    }
}
