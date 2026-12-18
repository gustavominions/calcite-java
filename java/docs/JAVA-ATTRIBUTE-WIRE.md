# Ordered entity attribute updates

Reference: ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80,
Minecraft 26.4.1 / protocol 779.

PlayAttributePackets implements the clientbound update_attributes body:
entity ID, ordered attribute snapshots, each attribute's numeric registry
ID, raw binary64 base, and ordered modifiers. Modifiers have a resource
identifier, a binary64 amount, and one of the three vanilla operations.
The codec never sorts rows or modifiers. It carries the simulation's
serialized rows as given rather than calculating or applying attributes.

The built-in name lookup contains 40 stock attribute IDs. The optional
remap takes an already authorized recipient projection and remaps only
the attribute ID, as Calcite does before packet framing. It does not
rewrite entity IDs, identifier strings, values or ordering, and it does
not install or negotiate a custom registry. Malformed counts, truncated
or trailing data, unsupported operations, duplicate attribute/modifier
identities and negative translated IDs fail closed. The collection
ceilings are local resource limits, not claims about Mojang's limits.

The native fixture calls the original Attributes.syncable and take_synced
methods for initial and dirty snapshots, then the original client_packet
with an actual Calcite attribute ID remap. The seven packet bodies compare
byte-for-byte with Java. They cover an attribute that does not synchronize,
one replaced modifier moving to the end, a cleared modifier list, raw
binary64 signed zero, and both stock-ID and extended-ID remaps.

The independent local Mojang oracle verifies all 40 registry IDs and
round-trips the six stock packet bodies exactly. It separately verifies
that the stock codec rejects the extended native fixture's modded ID 200.
The extended fixture is a byte-level Calcite comparison only, not a claim
of stock client support. No actual world entity, watcher or public
network listener is changed; no vendor data is distributed.

To regenerate the packet witness, in a disposable pinned upstream
checkout with its pinned Calx compiler:

    cp /path/to/java/tools/reference/attribute_wire_fixture.calx src/attribute_wire_fixture.calx
    calx build --release src/attribute_wire_fixture.calx -o /tmp/attribute-wire-fixture
    /tmp/attribute-wire-fixture

After running the Java tests, the separate offline oracle uses a
hash-verified local official bundle:

    python3 tools/check-vanilla-attributes.py --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25
