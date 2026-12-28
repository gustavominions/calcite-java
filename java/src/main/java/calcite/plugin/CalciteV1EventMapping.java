package calcite.plugin;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Name, scope and field lookup for the pinned built-in event catalog. */
public final class CalciteV1EventMapping {
    // One explicitly ported later region event. Keep the base 1.1 ABI and generated
    // tables intact; subscribing to known event IDs does not require a newer import.
    static final int PISTON_COMMITTED=75;
    private static final CalciteV1Catalog.Event PISTON_RECEIPT=new CalciteV1Catalog.Event(PISTON_COMMITTED,
            "piston_committed",1,false,10,java.util.List.of(
            new CalciteV1Catalog.Field("world","handle:world",false,false),
            new CalciteV1Catalog.Field("pos","block_pos",false,false),
            new CalciteV1Catalog.Field("extending","bool",false,false),
            new CalciteV1Catalog.Field("blocks","list:block_pos",false,false),
            new CalciteV1Catalog.Field("destinations","list:block_pos",false,false),
            new CalciteV1Catalog.Field("states","nbt",false,false),
            new CalciteV1Catalog.Field("destroyed","list:block_pos",false,false)));
    private static final CalciteV1WasmImportContract.Event MENU_SOURCE=CalciteV1WasmImportContract.publishedEvents().get(61);
    private static final CalciteV1Catalog.Event MENU=new CalciteV1Catalog.Event(61,MENU_SOURCE.name(),MENU_SOURCE.scopesMask(),MENU_SOURCE.cancellable(),MENU_SOURCE.sinceMinor(),MENU_SOURCE.fields());
    private static CalciteV1Catalog.Event fromPublished(int id){
        var e=CalciteV1WasmImportContract.publishedEvents().get(id);
        return new CalciteV1Catalog.Event(id,e.name(),e.scopesMask(),e.cancellable(),e.sinceMinor(),e.fields());
    }
    private static final CalciteV1Catalog.Event WORLD_STATE=fromPublished(80),RULE_CHANGE=fromPublished(81);
    private static final Map<String, CalciteV1Catalog.Event> BY_NAME = index();

    private CalciteV1EventMapping() {}

    private static Map<String, CalciteV1Catalog.Event> index() {
        var names = new LinkedHashMap<String, CalciteV1Catalog.Event>();
        for (var event : CalciteV1Catalog.EVENTS) {
            if (names.put(event.name(), event) != null)
                throw new IllegalStateException("duplicate built-in event name: " + event.name());
        }
        names.put(PISTON_RECEIPT.name(),PISTON_RECEIPT);names.put(MENU.name(),MENU);
        names.put(WORLD_STATE.name(),WORLD_STATE);names.put(RULE_CHANGE.name(),RULE_CHANGE);
        return Map.copyOf(names);
    }

    public static Optional<CalciteV1Catalog.Event> byName(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(BY_NAME.get(name));
    }

    public static Optional<CalciteV1Catalog.Event> byId(int id) {
        return Optional.ofNullable(id==PISTON_COMMITTED?PISTON_RECEIPT:id==61?MENU:id==80?WORLD_STATE:id==81?RULE_CHANGE:CalciteV1Catalog.event(id));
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
