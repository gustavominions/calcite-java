# CAL-3146 (#1818): read the explicitly supplied vanilla archive once

Native revision `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/pack/vanilla.calx::vanilla_data_both` gets its pinned client data
stretch once, then gives the start both its ZIP and world resource views.
When `keep` fails, both use the authenticated in-memory archive, not a
second acquisition. `test/cal_3146.calx` exercises a regular file blocking
the cache directory. The native rig also has a separately pinned local
server-bundle path, `vanilla_jar`.

Java's online server already requires an explicitly supplied, pinned
26.4.1 server bundle. The online factory formerly reopened that same
file for each owner. It now shares one boot's verified immutable archive
among crafting (including station recipes), advancements, loot, spawn
settings, environment/language, structure-set tags, jigsaw pools, and
templates. A new ordinary world uses the same authenticated archive for
its independent initial-generation catalogs; it does not share mutable
decode caches with the live factory.

The outer file is read once into a size-bounded buffer; its complete
SHA-256 is verified before processing. The inner server and bundled Gson
are independently bounded and checked against the existing pins. Only
private authenticated inner bytes survive acquisition; readers have
independent cursor positions, retain their own per-entry limits and
parsers, and never need to reopen a replaceable pathname. There is no
global archive cache and no write to the installation or a boot-cache
file. Existing Path-based callers keep explicit local verified admission.

Evidence:
- `OnlineLocalBootBundleTest` runs the actual factory from a directory
  whose `cache` is a regular sentinel file. JFR `jdk.FileRead` reports
  exactly 64,187,408 bytes from the supplied JAR for all nine catalog
  passes, including the optional language. The sentinel is unmodified,
  no cache data is written, and subsequent absent/wrong local inputs fail.
- `tools/reference/reproduce-local-boot-bundle.sh` extracts the actual
  native `vanilla_jar` and pin/helpers from the revision above. Against the
  same explicitly supplied server JAR, all 10,285
  manifest rows from `data/` and both language files (name, size, SHA-256)
  matches two independent readers of the Java snapshot byte for byte.
  Output SHA-256:
  `cc29ed0f749a38344ea1a359094de8b9f63f9640c0ea9470357088f0d7f9e3d7`.
  Reproduce the Java side using
  `calcite.OnlineLocalBootBundleTest --manifest /path/to/server-26.4.1.jar`.
- Existing first-level physical save/journal/cold-reopen,
  environment, rocket recipe, 3,200-row local difficulty, and
  abandoned-camp jigsaw regressions passed with the authentic bundle.

This is a partial port of the single acquisition principle to Java's
existing local-asset owner, not the native client-stretch/cache owner.
No launcher search, download, cache publication, retry, boot-cache
serialization, or native `vanilla_data_both`/client-stretch equivalence
is claimed. No benchmark, startup-latency, or server throughput result
is implied by the acquisition count.
