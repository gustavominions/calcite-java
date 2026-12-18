# Offline registry comparison from real configuration packets

The detached Java `registries` probe reads the same authenticated local
configuration snapshot as the production join path. Instead of loading a
fixture answer table, it projects four views from `select_known_packs`,
`registry_data` and `update_tags`: known-pack tuples, ordered synchronized IDs
and compact-data flags, sorted tag names with original member order, and
full data indexed by registry name. The full data uses the original NBT bytes
between offsets checked by the bounded production network reader, so Java never
re-encodes them or sorts Calx's NBT keys.

No snapshot or Mojang data is bundled. Supply the explicit, SHA-verified
`registry-wire-779.bin` described in [JAVA-VANILLA-REGISTRIES.md](JAVA-VANILLA-REGISTRIES.md).
The default adapter does **not** advertise this probe without that file.
A wrong checksum or incompatible file is rejected before advertising. This does
not port the original loader that builds an export from arbitrary data packs,
and does not change the server's live configuration or packet limits.

With the local input present, all **167/167** sealed cases are byte-identical to
the original Calx adapter (34 full registries, 131 tag lookups, known packs, and
synchronized order). They also match all 167 published 26.4.1 Vanilla hashes.
An independent run of the real official Vanilla codec matched the recording;
its raw NBT ordering differs from Calcite in the three cases already marked
unordered by the original fixture: biome, dimension type and timeline.
The sealed Vanilla comparator sorts only the specified compound keys, never
entry order, list elements or the original-Calx byte axis.

```sh
./build.sh build
python3 tools/parity_inventory.py \
  --upstream /checkout/of/pinned/calcite \
  --native-adapter /path/to/original-rig \
  --native-receipt /path/to/original-rig.json \
  --registry-snapshot /path/to/registry-wire-779.bin \
  --probe registries --gate native-slice --report registries-parity.json
```

`CALCITE_TEST_REGISTRY_SNAPSHOT=/path/to/registry-wire-779.bin ./build.sh test`
also exercises the real snapshot. Without it, the Java test independently
builds deliberately nonlexical packet/entry orders, ensuring the view cannot
just return fixed outputs. `tools/reference/RegistryOracleMain.java` runs the
upstream Vanilla `RegistriesProbe` in a detached framed process. Compile it
against the pinned Vanilla adapter classes, official 26.4.1 server JAR, and
bundled libraries, and run it on JDK 25. It starts no Minecraft server.
