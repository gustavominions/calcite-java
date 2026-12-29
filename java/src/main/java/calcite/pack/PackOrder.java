package calcite.pack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/** Selection order for packs that have already been discovered, not discovery itself. */
public final class PackOrder {
    private PackOrder() {}

    public enum Source { BUILT_IN, FEATURE, WORLD, PLUGIN }
    public record Found(String id, Source source, int features,boolean belowWorld) {
        public Found(String id, Source source, int features) { this(id, source, features,false); }
        public Found(String id, Source source) { this(id, source, 0,false); }
    }

    public record BootOptions(List<String> enabled, List<String> disabled, int features,
                              boolean initial, boolean safe) {
        public BootOptions {
            enabled = List.copyOf(enabled);
            disabled = List.copyOf(disabled);
        }
    }

    public enum Level { INFO, WARN, ERROR }
    public record Line(Level level, String message) {}
    public record Selection(List<Integer> order, List<String> enabled, List<String> disabled, int features,
                            List<Line> logs) {
        public Selection {
            order = List.copyOf(order);
            enabled = List.copyOf(enabled);
            disabled = List.copyOf(disabled);
            logs = List.copyOf(logs);
        }
    }

    /** Drops missing packs on reload but keeps repeated selections. */
    public static List<String> rebuildSelected(List<String> selected, List<Found> found) {
        var kept = new ArrayList<String>();
        for (String id : selected) {
            for (Found pack : found) {
                if (pack.id().equals(id)) kept.add(id);
            }
        }
        return List.copyOf(kept);
    }

    /** Appends newly discovered packs, then restores plugin pack order from the repository. */
    public static List<String> newPacks(List<String> current, List<Found> found, List<String> disabled) {
        var names = new ArrayList<>(current);
        for (Found pack : found) {
            if (!disabled.contains(pack.id()) && !names.contains(pack.id())) names.add(pack.id());
        }
        return List.copyOf(pluginsLast(names, found));
    }

    private static List<String> pluginsLast(Iterable<String> names, List<Found> found) {
        var ordered = new ArrayList<String>();
        var present = new HashSet<String>();
        for(String id:names)present.add(id);
        var low=new ArrayList<String>();var high=new ArrayList<String>();
        for(Found pack:found)if(pack.source()==Source.PLUGIN&&present.contains(pack.id()))
            (pack.belowWorld()?low:high).add(pack.id());
        // Native D2548/D2686 inserts low plugin packs right above vanilla,
        // in actual supplied plugin order; high packs remain last.
        if(!present.contains("vanilla"))ordered.addAll(low);
        for(String id:names){
            if(id.startsWith("plugin/"))continue;
            ordered.add(id);if(id.equals("vanilla"))ordered.addAll(low);
        }
        ordered.addAll(high);
        return ordered;
    }

    public static int defaultPlace(Source source, int selectedCount) {
        if (selectedCount < 0) throw new IllegalArgumentException("negative pack count");
        return source == Source.BUILT_IN ? 0 : selectedCount;
    }

    /** Chooses startup packs from descriptors already in repository order. */
    public static Selection select(List<Found> found, BootOptions options) {
        int forced = options.initial() ? 0 : options.features();
        int allowed = options.initial() ? PackFeatures.ALL : options.features();
        var logs = new ArrayList<Line>();
        if (options.safe()) return selection(found, List.of("vanilla"), forced, false, logs);

        var selected = new LinkedHashSet<String>();
        for (String id : options.enabled()) {
            if (indexOf(found, id) == -1) logs.add(new Line(Level.WARN, "Missing data pack " + id));
            else selected.add(id);
        }
        for (Found pack : found) {
            String id = pack.id();
            if (options.disabled().contains(id)) continue;
            int missing = pack.features() & ~allowed;
            if (selected.contains(id)) {
                if (missing != 0) {
                    logs.add(new Line(Level.WARN, "Pack " + id + " requires features " + PackFeatures.names(missing)
                            + " that are not enabled for this world, disabling pack."));
                    selected.remove(id);
                }
            } else if (pack.source() != Source.FEATURE) {
                if (missing == 0) {
                    logs.add(new Line(Level.INFO, "Found new data pack " + id + ", loading it automatically"));
                    selected.add(id);
                } else {
                    logs.add(new Line(Level.INFO, "Found new data pack " + id
                            + ", but can't load it due to missing features " + PackFeatures.names(missing)));
                }
            }
        }
        if (selected.isEmpty()) {
            logs.add(new Line(Level.INFO, "No datapacks selected, forcing vanilla"));
            selected.add("vanilla");
        }
        return selection(found, pluginsLast(selected, found), forced, true, logs);
    }

    /** Applies an explicit selection without startup defaults or forced features. */
    public static Selection reselect(List<Found> found, List<String> names) {
        return selection(found, names, 0, true, new ArrayList<>());
    }

    private static Selection selection(List<Found> found, List<String> names, int forced,
                                       boolean disableInactive, List<Line> logs) {
        var order = new ArrayList<Integer>();
        int provided = 0;
        for (String id : names) {
            int index = indexOf(found, id);
            if (index >= 0) {
                order.add(index);
                provided |= found.get(index).features();
            }
        }
        int missing = forced & ~provided;
        for (int i = 0; i < found.size() && missing != 0; i++) {
            Found pack = found.get(i);
            int gives = pack.features();
            if (pack.source() == Source.FEATURE && (gives & missing) != 0 && (gives & forced) == gives) {
                order.add(i);
                logs.add(new Line(Level.INFO, "Found feature pack ('" + pack.id()
                        + "') for requested feature, forcing to enabled"));
                missing &= ~gives;
            }
        }
        var enabled = new ArrayList<String>();
        var disabled = new ArrayList<String>();
        int features = forced;
        for (int i : order) {
            Found pack = found.get(i);
            enabled.add(pack.id());
            features |= pack.features();
        }
        if (disableInactive) {
            for (int i = 0; i < found.size(); i++) {
                if (!order.contains(i)) disabled.add(found.get(i).id());
            }
        }
        return new Selection(order, enabled, disabled, features, logs);
    }

    private static int indexOf(List<Found> found, String id) {
        for (int i = 0; i < found.size(); i++) {
            if (found.get(i).id().equals(id)) return i;
        }
        return -1;
    }
}
