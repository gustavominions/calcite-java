package calcite.plugin;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Name, scope and field lookup for the pinned built-in event catalog. */
public final class CalciteV1EventMapping {
    private static final Map<String, CalciteV1Catalog.Event> BY_NAME = index();

    private CalciteV1EventMapping() {}

    private static Map<String, CalciteV1Catalog.Event> index() {
        var names = new LinkedHashMap<String, CalciteV1Catalog.Event>();
        for (var event : CalciteV1Catalog.EVENTS) {
            if (names.put(event.name(), event) != null)
                throw new IllegalStateException("duplicate built-in event name: " + event.name());
        }
        return Map.copyOf(names);
    }

    public static Optional<CalciteV1Catalog.Event> byName(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(BY_NAME.get(name));
    }

    public static Optional<CalciteV1Catalog.Event> byId(int id) {
        return Optional.ofNullable(CalciteV1Catalog.event(id));
    }

    /** The catalog may allow a single event in several scopes. */
    public static boolean acceptsScope(CalciteV1Catalog.Event event, CalciteV1.Scope scope) {
        return event != null && scope != null && (event.scopesMask() & scope.bit()) != 0;
    }

    public static Optional<CalciteV1Catalog.Field> field(CalciteV1Catalog.Event event, String name) {
        if (event == null || name == null) return Optional.empty();
        return event.fields().stream().filter(field -> field.name().equals(name)).findFirst();
    }
}
