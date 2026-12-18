# Detached world-folder compatibility oracle

The Linux-only experimental `world_folder` v6 probe handles the sealed
world-folder operations in a bounded in-memory filesystem. It applies lexical
allowlist rules and resolves only virtual fixture entries; fixture paths and
links never read, create, follow, rename or delete host files. Session markers,
level and player backups, JSON and NBT are represented solely as fixture bytes.
The Java port does not change the active server's open, lock, migration or
persistence behavior.

The sealed suite covers world open/close, metadata existence checks, NBT
load and fallback/retry, level-version checks, saved data, player data fallback,
statistics and advancements JSON, lexical link policy, and a selected
historical player migration subset. The latter includes real respawn, UUID,
entity and equipment transforms, typed map order and bounded early item
componentization. Unknown migration schemas or shapes may return
`unimplemented`; this does not claim the complete data fixer, arbitrary modern
or legacy worlds, Windows filesystem semantics, or engine-level parity.

Opt in with `--experimental-world-folder` on Linux, independently of other
experimental probes or local game-asset flags. The oracle is omitted from
the default adapter hello. It does not require a local game asset bundle for
the Java implementation. A strict reference comparison uses pinned Calcite's
verified native adapter and recorded Mojang hashes.

All 258 sealed cases match both pinned Calcite and the recorded Mojang hashes.
A fresh independent run of the same official implementation matched 257
byte-for-byte; in one historical player upgrade, two adjacent NBT compound
keys appeared in a different order with identical decoded values. The
recorded and pinned-Calcite comparisons are not normalized.
