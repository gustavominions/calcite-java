# Verified clean Play metadata from actual configured registries

`PinnedJoinWire` uses name-based references when the world owner supplies a
clean-join catalogue. A dimension **instance** key and its **dimension type**
key are separate; the wire ID of the type comes from the very same
`PinnedVanillaRegistrySnapshot` already used for configuration. Named world
clocks are mapped by the same rule. Missing type/clock entries, duplicate clock
IDs, or a committed player for a different verifier-bound UUID do not produce
packets. Caller-defined ordering is preserved rather than replaced by map order.

The controlled test world uses dimension instance `fixture:deep`, vanilla
Nether type (network ID 3), a saved pose, and a global compass spawn in the
Overworld. The inactive End instance is not included in the Play login
dimension list. The two named world clocks resolve to IDs 0 and 1 from the
local pack. A distinct other profile and the verified local profile are sent
in the two initialization packets. The level access, recipe book, command
tree and inventory are bounded clean-join fixtures, not loaded gameplay data.

Both compact and full registry synchronization were run across encrypted
and compressed loopback, with a local fixture verifier, before the owner
committed spawn after the acknowledgement. All **22** Play bodies matched
the native Calcite fixture byte for byte. The official Mojang codecs accepted
all 22 Java packets, with value comparison when dimensions or clocks reencode
in an unspecified order. The native fixture is generated locally with
`tools/reference/pinned_play_metadata_fixture.calx` against the same pinned
Calx source and official JAR as the registry snapshot exporter.

Use the locally generated registry snapshot described in
[JAVA-VANILLA-REGISTRIES.md](JAVA-VANILLA-REGISTRIES.md):

    CALCITE_TEST_REGISTRY_SNAPSHOT=/local/registry-wire-779.bin ./build.sh test

The independently reproducible Mojang check uses the same arguments as the
registry check, replacing `--registries` with
`--pinned-play /local/registry-wire-779.bin`.

The test stops before chunks. It does not ship Mojang assets or establish a
real client login, network authentication, a signed-chat service, full command
or recipe support, or complete gameplay. No default listener is enabled.
