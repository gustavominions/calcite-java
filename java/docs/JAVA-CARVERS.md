# Java carvers: local reference setup

The Java carvers adapter operates on detached chunks. It ports cave room and tunnel paths, canyon width and pitch, biome-selected and explicit carver lists, vertical clipping, aquifer fluids and post-processing, and the below-zero upgrade with saved upper blocks. The implementation does not enable fresh terrain, migration, or edits in the server listener.

The default oracle greeting does not advertise `carvers`. The adapter needs two isolated, checksum-verified exports from a local Minecraft 26.4.1 bundle. The generated files are not distributed. See [surface materials](JAVA-SURFACE-MATERIALS.md) for the first export. The extractors read the JAR as an archive and never launch it.

```sh
python3 java/tools/extract-surface-materials.py /path/to/server-26.4.1.jar /tmp/calcite-surface.json.gz
python3 java/tools/extract-carver-assets.py /path/to/server-26.4.1.jar /tmp/calcite-carvers.json.gz
java -cp java/target/jdk-build/classes calcite.oracle.Main \
  --surface-assets /tmp/calcite-surface.json.gz \
  --carver-assets /tmp/calcite-carvers.json.gz
```

The carver export contains configured carvers, per-biome carver selectors and their holder tags, and the uncarvable block list. The loader verifies the compressed SHA-256 before decompression, limits encoded and decoded data to 1 MiB, then verifies the canonical payload SHA-256. Each adapter owns its own verified configuration instance.

For authored integration fixtures, supply both `CALCITE_TEST_SURFACE_ASSETS` and `CALCITE_TEST_CARVER_ASSETS` to `java/build.sh test`. Without the exports the archive and protocol guards, synthetic geometry, and saved-state merge can still be tested. Use `java/tools/parity_inventory.py --probe carvers --surface-assets … --carver-assets …` with the pinned Calcite checkout and native adapter receipt to enumerate both parity axes.

The authored portable fixtures carry only our input JSON and output digests. The full `carvers` probe also replays the pinned original scripts and frozen ordered bytes, including signed coordinate limits and below-zero upgrades. A passing carver probe does not validate decoration, structure starts, older saved-chunk readers, or gameplay integration.
