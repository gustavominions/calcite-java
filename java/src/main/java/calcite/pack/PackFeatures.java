package calcite.pack;

import java.util.HashSet;
import java.util.List;

final class PackFeatures {
    private static final List<String> PATHS = List.of(
            "vanilla", "trade_rebalance", "redstone_experiments", "minecart_improvements");
    static final int ALL = (1 << PATHS.size()) - 1;

    private PackFeatures() {}

    record Id(String namespace, String path) {
        @Override public int hashCode() { return 31 * namespace.hashCode() + path.hashCode(); }
        @Override public String toString() { return namespace + ":" + path; }
    }

    static String names(int bits) {
        return String.join(", ", ids(bits));
    }

    static List<String> ids(int bits) {
        var ids = new HashSet<Id>();
        for (int i = 0; i < PATHS.size(); i++) {
            if ((bits & (1 << i)) != 0) ids.add(new Id("minecraft", PATHS.get(i)));
        }
        return ids.stream().map(Id::toString).toList();
    }

    static int bit(Id id) {
        int at = id.namespace.equals("minecraft") ? PATHS.indexOf(id.path) : -1;
        return at >= 0 ? 1 << at : 0;
    }
}
