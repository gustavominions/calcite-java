package calcite.plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Permission registrations owned by loaded plugins. Access is serialized by PluginHost. */
final class PluginPermissions {
    static final int OK = 0, BAD_ARGUMENT = -1, CONFLICT = -12;
    static final int EVERYONE = 0, OP_LEVEL_4 = 4, NOBODY = 5;

    record Node(String owner, int defaultLevel) {}
    record Registration(String name, int defaultLevel, boolean namespace) {}

    private final Map<String, Node> nodes = new TreeMap<>();
    private final Map<String, Node> namespaces = new TreeMap<>();
    private long version;

    static boolean validNode(String node) {
        return node != null && !node.isEmpty() && node.length() <= 128
                && !node.startsWith(".") && !node.endsWith(".") && !node.contains("..")
                && node.matches("[a-z0-9_.-]+");
    }

    /** Check against a private copy so a failed load cannot publish registrations. */
    PluginPermissions copy() {
        var copy = new PluginPermissions();
        copy.nodes.putAll(nodes);
        copy.namespaces.putAll(namespaces);
        copy.version = version;
        return copy;
    }

    int register(String owner, Registration registration) {
        String name = registration.name();
        int level = registration.defaultLevel();
        if (!validNode(name) || level < EVERYONE || level > NOBODY) return BAD_ARGUMENT;
        if (registration.namespace() && (name.length() > 126
                || !(name.equals(owner) || name.startsWith(owner + ".")))) return BAD_ARGUMENT;
        var table = registration.namespace() ? namespaces : nodes;
        Node previous = table.get(name);
        if (previous != null && !previous.owner().equals(owner)) return CONFLICT;
        var next = new Node(owner, level);
        if (!next.equals(previous)) {
            table.put(name, next);
            version++;
        }
        return OK;
    }

    void removeOwner(String owner) {
        boolean changed = nodes.values().removeIf(node -> node.owner().equals(owner));
        changed |= namespaces.values().removeIf(node -> node.owner().equals(owner));
        if (changed) version++;
    }

    boolean anyOpenDefaults() {
        return nodes.values().stream().anyMatch(n -> n.defaultLevel() < OP_LEVEL_4)
                || namespaces.values().stream().anyMatch(n -> n.defaultLevel() < OP_LEVEL_4);
    }

    long version() { return version; }
    void invalidate() { version++; }

    int defaultOf(String name) {
        Node exact = nodes.get(name);
        if (exact != null) return exact.defaultLevel();
        if (validNode(name)) {
            for (int i = name.length() - 1; i > 0; i--) {
                if (name.charAt(i) != '.') continue;
                Node prefix = namespaces.get(name.substring(0, i));
                if (prefix != null) return prefix.defaultLevel();
            }
        }
        return OP_LEVEL_4;
    }

    boolean allows(String name, int operatorLevel, PluginHost.PermissionAnswer answer) {
        return switch (answer) {
            case GRANTED -> true;
            case DENIED -> false;
            case DEFAULT -> {
                int level = defaultOf(name);
                yield level == EVERYONE || (level != NOBODY && operatorLevel >= level);
            }
        };
    }

    List<Registration> registered() {
        var result = new ArrayList<Registration>();
        nodes.forEach((name, node) -> result.add(new Registration(name, node.defaultLevel(), false)));
        namespaces.forEach((name, node) -> result.add(new Registration(name, node.defaultLevel(), true)));
        return List.copyOf(result);
    }
}
