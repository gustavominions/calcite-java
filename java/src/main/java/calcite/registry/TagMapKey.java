package calcite.registry;

import calcite.pack.PackResourceStacks.Id;

/** Native Identifier tree-bin tie order, not the path-first registry list order. */
record TagMapKey(Id id) implements Comparable<TagMapKey> {
    @Override public int hashCode() { return id.hashCode(); }

    @Override public int compareTo(TagMapKey other) {
        int namespace = id.namespace().compareTo(other.id.namespace());
        return namespace == 0 ? id.path().compareTo(other.id.path()) : namespace;
    }
}
