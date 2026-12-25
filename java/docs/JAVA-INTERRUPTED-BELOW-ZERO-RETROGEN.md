# CAL-3243 — bounded interrupted below-zero retrogen

Base: java-port `05356a51`; source `ellipog/calcite@0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (#1821, `src/worldgen/generator.calx` parked_with, `src/worldgen/region.calx` RegionChunk.saved, `src/worldgen/scheduler.calx` goes_on_below_zero, `src/test/cal_3243.calx`). Native keeps the Retrogen record below its target status, uses the record's past_features / past_spawn on re-admission, and keeps Upgrade and the generated state. The native test target is SPAWN, not FULL.

Ported existing Java's conservative saved-prefix resume owner:
* Pre-terrain below-zero target SPAWN is equivalent to target FULL for past features/spawn.
* Parked modern TERRAIN or FEATURES with typed below-zero SPAWN/FULL retrogen, 24 stock Overworld sections, safe palettes, unlit/no unsupported sidecars, no entity/structure handoff: use saved terrain/quarts, marks and ticks rather than rerunning terrain. TERRAIN performs its own restricted -64..-1 decoration once; FEATURES doesn't replay. FULL dependencies are read-only.
* Bypass ordinary fresh spawn guard because target implies past spawn. Require exact stock generator/settings owner; preserve UpgradeData, blending, other saved metadata. Clear retrogen only on publication of completed FULL. Retain existing compare-before-write and withdrawn demand checks.
* Tighten noncenter parked retrogen handling: no fallback to fresh generation.

Regression (actual JDK21, asset files from the pinned stock generator, assertions enabled, physical Anvil):
* InterruptedBelowZeroRetrogenTest: 225 required inputs. TERRAIN resume performed one feature pass, changed 1,588 below-zero blocks, kept all 81,920 y>=0 states and a below-zero saved golden-block marker. No ordinary spawn guard (test seed's random first float <0.1f), no new mobs, UpgradeData/blending kept. Physical FEATURES save contains the original retrogen, reopened in a new owner, zero own feature passes. FULL 50,146 bytes exactly equal to first path, every one of 224 FULL neighbor slot bytes identical. Supported target FULL guard checked; invalid lit/target/entity input, foreign generator and partial dependent rejected.
* UpstreamSaveGuardsTest: pass.
* StockRetrogenBiomeOverlayTest: pass, 4 physical Anvil owners, 6,144 quart comparisons.
* StructuredEmptyTerrainResumeTest: pass, 225 physical inputs, same FULL bytes 17,707, all neighboring slots unchanged.

Scope/limitations: This does not implement native global parking/renewal of arbitrary unfinished neighboring terrain or FEATURES chunks, nor partial-disk serialization by the ticket owner, late cross-column writes into live FULL imposters, saved real entities/starts handoff or retrogen targets other than SPAWN/FULL. The test constructs a physical FEATURES record from real decoration output, not a Java automatic shutdown partially parked record. Deliberately impossible dependencies refuse without a write, and no whole-source or native cross-language equivalence is claimed. No change on performance branch or any publication.
