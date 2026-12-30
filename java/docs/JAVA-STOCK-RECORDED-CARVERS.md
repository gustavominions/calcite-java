# CPU reference: recorded stock carver paths

Native `worldgen/carver.calx` (`Corners`, `CarveSlot`, `record_start`,
`record_cave`, `record_canyon`, `replay_slot`) and `worldgen/carver_fast.calx`
(`record_tunnel_rec`, `replay_tunnel_rec`) retain target-independent paths at
source-chunk positions. Java previously reran the source RNG for every target's
289 origins. The existing explicit `FreshWorldTerrain.generateCpuReference`
now uses an owner-local 32×32 direct-map window with exact signed keys. It keeps
native RNG order, tunnel branch boundaries, reached-step distance checks,
widths, ellipsoid doubles and the caller's vertical mask cuts. Bounds only
reject impossible intersections. Per-owner seed/biome source/shape stay fixed.
No target's immutable mask or structure-adjusted density is reused as an
origin record. Retention is limited to 32,768 ellipsoids and 4 MiB accounted
payload; oversized recordings, non-world coordinates and conservative work
budget exhaustion use the existing exact scalar path. No new external input
or generation admission.

`java/tools/native_stock_recorded_carvers.calx` builds with the pinned Calx
source and compiler. It queries actual native persistent `Corners` for 72
masks across three stock source/seed profiles: fixed plains (42), Overworld
multi_noise (-47), fixed Nether wastes (3070). Includes adjacent columns,
direct-map wrap/return, disjoint/partial levels, upgrading cuts and signed
world edges. Feed its raw little-endian rows to
`calcite.world.NativeRecordedCarversTest` with
`CALCITE_TEST_CARVER_ASSETS` pointing at the existing pinned stock projection.
The test also compares every mask against Java's independent scalar path.
Exact 5,627,904 cells, 83,162 carved, 1,406,976 raw bytes SHA-256
`90a2320d61ce8d39962772d459dbab44494e3b8d45f3227b04e28c876850eb0a`;
5,885 versus 20,808 source lookups, peak 31,688 ellipsoids / 1,531,832
accounted bytes. Existing `NativeSurfaceHandoffTest` exercises the real
CPU reference through surface materials, structures, carvers, heights,
biomes and fluid postprocessing alongside the ordinary owner.

An isolated trial using JDK 21, pinned CPU6, three fresh forks, four warmups
and five samples per implementation/fork, used the actual carver owner on
36 adjacent columns. All output hashes matched. Pooled p50 elapsed
75.537→22.980 ms, CPU 48.625→10.424 ms; 15/15 pairs faster, median paired
3.879× elapsed / 4.560× CPU. This is a Java-only component measurement,
not Calx-vs-Java server throughput. The same trial's full nine-column fresh
owner did **not** show a repeatable end-to-end gain (median paired elapsed
0.970×, CPU 0.930×); 5 complete native adapter frames (16 full columns,
412,360 bytes) were exact before gating. Consequently ordinary short-lived
terrain/cohort/retrogen requests and explicitly written carvers remain scalar.
The recording window belongs only to the already-existing explicit offline
CPU reference; no production default, performance branch, GPU or general
live generation claim follows from this proof.
