# Stock player selector scan and distance ordering

Scope: native `command/selector.calx` (`Test.Alive`, `Selector.area`, `Degrees.admits`) and `server/network.calx` (`players_found`, `selects`, `player_passes`, `by_distance`, `by_joining`, `level_order`) in the existing Java stock player-only command path (#1789). No newly accepted selector options, guest API, permissions, entities, network, replay or admission changes.

The native selector rejects dead/removed players for `@e` and `@n` but not `@a` and `@p`. Known live stock player health/body status now follows these gates; detached callers without authoritative health preserve the prior compatibility, while a dead body still fails. Rotation endpoints parse and wrap in f32. The box calculation includes the native finite upper-distance box and applies the positive one-block extent before adding the origin. Geometry and squared-distance use the original operation order.

A native arbitrary selection stops at its limit. Already ordered owner snapshots no longer allocate a sorted copy. Distance keys are computed once; stable nearest/furthest limit-one scans retain only the extreme (ties keep entry order), and larger limits sort once over keyed rows. The native strict comparator's NaN insertion barrier is preserved for detached robustness. Random order remains the existing Java implementation; it is not a native random-stream claim. In particular, this does not port native nonplayer entity lookup, section ordering, spatial indexes, tags, teams, scores, NBT, predicates or unsupported selector semantics.

Evidence (Java 21, root stock baseline + scoped compile):

- 120 source-transcribed large scans, 384 players across dimensions, 4,848 selected rows in exact reference order. Geometry, limits, alive gate, entry/join order and tie cases are covered independently of the production selector implementation. The already-ordered arbitrary-limit-three fixture observes 387 input list accesses: 384 to establish owner ordering and only 3 more to select. No timing/TPS conclusion.
- 14 targeted source rows exercise dead bodies, nearest/furthest and local ties, f32 rounding, wrapped degrees, zero/finite distance and a box face; 27 real scoreboard rescue batches preserve identical target row order and stored payload, with the no-target cut unchanged and cold reopen verified.
- Existing pinned 29 native selector rows and 57 physical batches still pass. Existing scoreboard objective/holder writes, join snapshot, 70 native suggestion rows, particle commands, execute plans, selector parser and signed-message selector regressions pass.
- Permission-level-one write and unsupported tag selector are still refused. No new source authority.
- New rows derive from the pinned native source; they are not a new native executable capture. Official client, whole-world selector coverage and performance claims remain open.
