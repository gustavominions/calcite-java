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

## Exact commit and actual standalone entry proof

The upstream commit `d8db81687ae48987ab692c23a9b1f9157464432b`
changes `vanilla_data_both` to always return the second data view:
when the stretch cannot be kept, this is `Data.of_zip(zip.copy())`
rather than an absent data view that forces a second acquisition.
Its `Boot.files` consumer keeps that memory view, and `write_rest`
serializes locations only where `Data.is_on_disk()`. Installed
launcher discovery, download and client stretch handling themselves
predate that delta.

`OnlineLocalBootServerTest` now launches the actual `ServerMain --play`
entry, not only a catalog constructor, in a fresh process with a
regular file obstructing the cache folder and the exact pinned full
local stock assets. The explicit new flat world runs five actual
ticks; an independent process reopens that world for another five
ticks. In both processes JFR `jdk.FileRead` records exactly 64,187,408
bytes from the authenticated server bundle, not two acquisitions.
The ordinary server listener starts and drains, the original cache
blocker is byte-identical, neither boot archive nor cache file is
created, and independent cold world reads confirm the same seed and
generation settings bytes. This is a test of actual local startup,
not a startup timing comparison.

The source of the normal-world creation route passes the same
verified boot bundle into its initial structure, jigsaw-pool and
template readers. Its expensive initial terrain generation was not
part of this bounded standalone proof. Java's memory-only local
archive still has no native disk-backed boot-cache serializer or
launcher/client-stretch acquisition path; the noncached acquisition
behavior of CAL-3146 is demonstrated without claiming broader
native cache/launcher equivalence or full revision parity.
