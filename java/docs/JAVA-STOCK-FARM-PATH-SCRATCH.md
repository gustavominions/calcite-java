# Ordinary farm single-target A* scratch

Pinned native `world/paths.calx::PathSearchScratch` and `world/path_finder.calx::find_path`, `Search.node`, heap insert/pop/change/up/down. The native level takes and returns its reusable generation-stamped node hash, primitive node columns and index heap on each search. Java's existing ordinary held farm path used new Step objects, a growing hash and heap for every request.

Port this scratch portion only within the existing ordinary stock farm neutral path owner. Reuse primitive node coordinates, kinds, cost/walked/from/heap-index columns, generation-stamped open-addressed native node hash, and indexed heap owned by the calling dimension. Each search resets its generation, cursor, node values and heap; wrap clears stale stamps, refusal unwinds the active buffer, and a disconnected immutable Path contains no scratch references. The single target, first-node/nearest heuristic, native node hash collisions, strict reach/range/visit bound, f32 operation order and equal-cost right-child heap selection remain the same. Foreign/reentrant, debug and across-only searches retain the previous generic path algorithm. The actual hostile/Blaze and all other path calls still use the original finder.

No change to held terrain/read guards, target normalization, evaluator, path lifetime, collision, target acquisition, body movement, RNG or ticket authority. This does **not** port the separate native persistent raw PathTypeCache, per-search type/floor memoization, delayed terrain-change recomputation or parallel path lanes. Those would require independent read-ownership evidence.

## Native and physical proof

The existing native 120-path reference is executed unchanged, then by `reproduce_stock_farm_path_scratch.py` with the actual native scratch taken and returned across all 120 searches. The raw path-type cache is fresh for each fixture, exactly as in the existing Java owner. Both native outputs match byte for byte (SHA-256 `85309bf9e3b588ad8fccce2a65c151bc52782dd270e6dc1668ca7c949ab00979` with pinned compiler `d41d6e11`). The script checks the exact native path source and fixture hashes.

`StockGroundAnimalPathOwnerTest` compares every complete path, including all native node fields and f32 costs, and all 65,532 ordered terrain reads between the original and reused Java finders across the 120 scenes. Returned paths remain immutable through later searches of unrelated geometry, including generation wrap. The actual held/cold Anvil owner repeats 240 native paths, retains 1,624 exact ordered node records, preserves physical chunks and ticket demand, and proves fresh search after a real cobweb refusal followed by restoration. The existing actual path lifetime suite passes all 231 native physical observations, with no new retained path on cold reload.

```sh
python3 java/tools/reference/reproduce_stock_farm_path_scratch.py . /tmp/farm-path-reused.calx
/path/to/pinned-calx run --stdin src/test/stock_ground_animal_path_fixture.calx < /tmp/farm-path-reused.calx > /tmp/farm-path-reused.tsv
sha256sum /tmp/farm-path-reused.tsv
```

## Scoped neutral evaluator + A* benchmark

The test's `--scratch-bench` mode runs the complete existing in-memory neutral evaluator and path finder over the same 120 checked scenes, comparing original object-based A* with the new reusable buffer. No geometry/cache/read change. Four alternating warmups, then ABBAABBA with 360 complete paths per sample (three sweeps), fresh JDK 21 JVMs pinned to CPU 8, `-Xms128m -Xmx256m -XX:-UsePerfData`. Every measured result hash `1861309380626319232` is identical. Per-fork medians, ms:

| fork | old wall | reused wall | old thread CPU | reused thread CPU |
|---|---:|---:|---:|---:|
| 1 | 105.631 | 78.015 | 49.164 | 36.005 |
| 2 | 95.407 | 66.725 | 38.045 | 33.522 |
| 3 | 187.633 | 172.448 | 81.618 | 81.160 |
| median of medians | 105.631 | 78.015 | 49.164 | 36.005 |

All three fork medians are favorable, though CPU in fork 3 is effectively flat and wall measurements vary with contention. Median-of-medians 1.35x elapsed and 1.37x thread CPU for this scoped evaluator/search; thread allocation 67,700,256 to 66,361,104 bytes per 360 paths (1.98% lower). A* buffers are only a small part of the existing path's allocation. These measurements do not include actual chunk I/O, entity turns, saves or an end-to-end comparison with Calx. No whole-server parity or performance claim.
