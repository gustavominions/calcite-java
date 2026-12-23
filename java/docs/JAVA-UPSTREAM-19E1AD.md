# upstream port checkpoint

Reference window: `6bfff64aa4dc04927f29af773d36a139e0f3042b..19e1adf0a81cc417912f7ee7e5d18f5f9ff448d4`.

The preceding sealed inventory was 85,976/85,976 against Calx on revision
`21d0fc84568e90651b4e26a4c3794ec04389f323` (Linux and Windows). This is not
a proof of the current native source or live server outside that inventory.

The new window contains 153 commits: 132 touching native non-test source,
10 touching native tests but no native non-test source, and 11 touching only
other paths. It changes 960 distinct paths, 447 under src (250 in src/test).
The non-test source count is 197; it includes directory, service and rig
modules and is not a count of Java files to implement.

See [the commit ledger](upstream-19e1ad-commits.tsv) for the frozen window.
`covered` means the specified native changes have a Java counterpart and
focused regressions; `partial` records the tested scope, not full source parity;
`review` means no conclusion from this audit, not necessarily missing code.
Do not infer a server-wide percentage from commit counts.

Stock item profile footprint (JDK 21 retained indexing structures, excluding
component payloads): 483,312 to 119,408 bytes, 75.29% less. All 207,378
component lookups over 1,686 items match the original; 463 non-identity
profiles are shared. No whole-server memory or TPS result is implied.

Equipment attribute hot path: 250,000 mixed stock lookups per fork, A/B/B/A/A/B,
four warmups and nine samples. Median 74.473 to 25.728 ms (2.90x);
884.8 to 19.2 bytes allocated per lookup (97.83% less). Same checksum
and 540,721 bit-exact numeric/list comparisons. Not a whole-server TPS claim.

Live item tracker benchmark: 2,048 stock items, 32 separated viewers, three
fresh JVM forks per variant. Median CPU 261.253 to 8.539 ms (30.59x), allocated
4,259,984 to 23,190.4 bytes per refresh (99.46% less). All six runs produced
12,480 packets with CRC32C 0ec36594.

Locator benchmark: 128 players, one changes per tick; 600 warmup and 1,200
timed ticks, eight independent JVM runs. New full scan versus new change-only
implementation: 1,346.882 to 150.290 ms (8.96x); 1,151,884 to 73,165 bytes/tick.
29,044 identical packet bodies, SHA256
923175741a7c0ba6bddc218a1cf523c915e5f88a8deb8a2f3e6e18cf3b0f9e0c.

Resident ID reads: loaded 32 pigs and 32 item drops, 16,384 random lookups
per fork, 5 JVMs each. Median 16.54 to 0.86 microseconds per query and
66,564 to 80 bytes allocated (99.88% less); digest 35bfb5f56273e001.
These benchmarks measure specific hot paths, not server-wide TPS.

[Performance branch integration audit](perf-integration/README.md) covers the
46 unique perf commits and avoids replacing newer runtime behavior with old
versions of conflicting files.

The `19e1adf0` strict reference profile pins compiler
`d41d6e119a66983359184bdde464281da7c4debb`. The compiler's Linux package
job completed on [Calx CI 51186172418](https://github.com/ellipog/calx/actions/runs/51186172418)
even though other platforms prevented publication of its release.
Artifact 17602548646 SHA256
fe7f4113104271dc93e5e01c37ac92666ee12bb1c648588acc391043b56b37f0;
contained checksums were verified. The local release adapter from the exact
checkout has SHA256 2f04920704357a9f9cbe616e2e5e10be99f1e16262e59f31efbb34f3614d7ad1.
All 41 expected JSON files and sealed fixtures match the preceding manifest,
40 probes and 85,976 cases. This establishes corpus identity, not yet full
cross-platform replay against the new executable.

64-cell block masks, six JDK21 forks: random tick selection 24.613 to 10.627 ms
(2.32x); conductor queries 39.795 to 28.829 ms (1.38x); same checksums.
The lazy mask build costs 35 ms over 1,024 mixed sections in this benchmark.
47,840 state/edit checks and 513 real selected callbacks match.

Ground navigation benchmark: 62 paths on held rough terrain, 1,198 ordered
positions SHA256 3d0a8b23761040827183a22abbf2465549c7084e7aa0d9208477dab1ec5d1df7
unchanged. Stand queries 219,109 to 49,415 (77.45% less);
median CPU 440.216 to 103.888 ms (4.24x), allocated 20,993,678.5 to
5,127,422.8 bytes/route (75.58% less) in six JDK21 forks. Separate primitive
node-index graph kernel 79.213 to 50.321 ms (1.57x), 800 exact route/debug
results incl hash collisions, checksum 90aec0868b366c3f. Not server TPS.

First release-adapter replay against 19e1adf0: Java revision 7f677573
ordinary Linux 84,862/84,862 and structures 89/89, total 84,951/85,591
eligible; 640 feature cases still pending at this checkpoint, Windows
not re-run. Vanilla six differences remain in the ordinary inventory.

The fork main was then fast-forwarded to `5560a62eaeccb76e436336ef5f0e97e898c419b6`.
The follow-on window contains three commits and 23 changed paths (20 under
src, 10 under src/test). They are tracked separately from the frozen
19e1adf0 reference: #1729 native test early-end check, #1727 Windows journal
merge file-handle closure, and #1730 stock gameplay/item/loot/flat-world
fixes. They are not silently counted against the earlier reference.

Region claim lookup (native 16x16 chunk cell buckets), 200 separated players
and 200 tickets, 120,000 point/box queries, six JVM forks: point median
50.398 to 3.748 ms (13.45x); box 88.821 to 9.032 ms (9.83x),
215.967 to 136.632 bytes/box query. 62,936 exact checks including old immutable
snapshots, signed/extreme coordinates and migration. Rebuilding 200 changing
snapshots costs 31.870 versus 46.019 ms, approximately 71 microseconds more
per rebuild; measured break-even ~182 point or 106 box queries, so the index
is for multi-actor snapshots with bounded fallback. Not a whole TPS result.

Natural spawn player grid, 200 separated players, six JVM forks: 120,000
combined queries 140.646 to 66.969 ms (2.10x); 100 tracked-grid builds
116.057 to 4.392 ms (26.42x), 4,315,168 to 83,720 bytes allocated per build
(98.06% less). Same 68,030 brute queries, 98,251 tracked chunks,
192 seeded real spawn attempts and 432 saved mobs with exact NBT/RNG/cap
hash f7643b9070b7c42843d18348b647be04c91fbc209c770f89934f9bee6ae3d57a.

Follow-on 5560a62e: #1727 native compiler move-order failure does not occur
in Java's synchronous close/read/replace lifecycle. The ordered sweep fix
instead stops on an older unlink failure, so newer journals cannot be
retired and resurrect old records; Linux actual cold-reopen test passed,
Windows-specific sharing test exists but has not been executed.
#1730 includes stock flat settings diagnostics (22 native cases), item
component semantic equality and ordinary healthy stop leave notices. Other
new loot-warning/gameplay paths remain to audit. This is not a claim of
full #1730 parity.

Complete Linux same-build result for Java `7f6775733245675edb96f15c3e88624a9aab77ce`
against native `19e1adf0`: **85,591/85,591** eligible cases, 385
platform excluded; Vanilla 85,585 matches and six mismatches. All 640
features and 89 structures replayed. The merged [exact inventory report](evidence/linux-19e1adf0-7f677573.json)
uses the verified [release adapter receipt](evidence/native-19e1adf0-receipt.json).
Report SHA256 ab20ca8e1925170fd9d6aebb9143a0787f0887300583cb1bdc6fba78c2e1007e.
Windows and later Java/native revisions are not inferred from this result.

Fork main advanced once more to `c469ddf9f1ec0f855f971fd04e095799028a96a3`.
#1731 changes the native crash-held socket protocol snapshot. Java's
cold reconnect/same-process reentry is not a crash-held native socket
handoff, so that lifecycle still needs implementation.

Snowball farm-shaped benchmark (6,900 loaded projectiles, six JVM forks):
64 snapshot reads median CPU 8.880 to 0.435 ms (20.41x), allocated
22,980,608 to 359,072 bytes; 12-viewer movement path 79.618 to 51.526 ms
(1.55x); 4,096 same-turn impact packets 130.155 to 5.223 ms (24.92x).
30,000 direct movement codecs and 3,694,833 ordered packet/saved-NBT bytes
exact, SHA256 e00cc8dec87bd8d312e339dcefd04947145f14fc2d830b35e292da4f5c493fb4.
Not farm/server TPS.

Follow-on #1730 actual loot functions/warnings are implemented for the
pinned stock facts, but arbitrary modifier command/provider dispatch is
still separate. #1729 early test-end gate now checks Java standalone
main returns with the JDK AST, and requires explicit final stdout receipts
for six real E2E fixtures; exit-77 remains a skip rather than a pass.

The current source tree at `c469ddf9` has 690 non-test Calx modules.
The Java production tree in this checkpoint has 1,032 Java files; class
granularity differs, so subtraction or division is not a port metric.
[Source traceability inventory](native-source-paths-c469ddf9.tsv) lists every
native path and explicit source-path references in 67 Java-mapped native
modules. Absence of a citation is not proof of missing implementation,
and presence is not full parity. Regenerate with `audit_native_paths.py`
against the intended native checkout after a major sync.
The [regional work map](JAVA-REGIONAL-WORK.md) distinguishes barrier policy,
worker terrain loans, independent RNG, local caps, and actual worker dispatch.

The `c469ddf9` strict reference profile uses the same exact compiler and corpus.
A fresh release adapter compiled from that exact source has SHA256
3644805ecbea2446ce115f2cd32d71339ed80abe03d7c60a54fdc5d506346d54.
Its binary is different from the 19e1adf0 adapter, hence previous results
do not establish parity for c469ddf9; replay is separate.

First regional worker slice: at most 512 columns, 896 primitive-array
bytes per 24-section column for immutable held FULL terrain facts. Four
actual worker threads produced 4,096 stock origin draws; 3,924 known and
172 mixed fallback, exact owner RNG, 335 mobs across 128 attempts, saved
NBT/local caps/next-RNG SHA256
a493086223b2aa3d3fcade62f79ab57c9bf7a9625feafbf1c93445c09d692a08.
Later two-worker paired origin test produced 317 identical mobs and
canonical state SHA256 49d5d13867b8ae02169e510b46a46e7719e73d1dbec16442b67314c334f9254e.
Stale regions, terrain changes and ticket withdrawal are rejected before
owner draws. Native regional RNG lifecycle and replay settings are modeled;
the default live server still runs the whole owner. See the separate missing
production scheduling milestones rather than claiming server parallelism.

Container/exact player checkpoint and additional stock loot/command paths
continue under the active world owner; unsupported virtual/provider contexts
are not treated as successfully implemented.

An opt-in `--java-no-perfdata` replay flag avoids JVM shared PID perfdata
files writing warning text into binary adapter stdout on the cloud runner.
It records the setting explicitly in runtime provenance and rejects mixtures
of different settings within a platform. Two parallel native `math` and
`strictmath` probe replays passed 73/73 each. Older runs retain their
original fingerprint and default behavior; this does not alter game logic.

Further stock #1708: handbuilt structure pieces and monument orientation
canonicalize with original saved coordinates before rewriting the actual
slot; 23 typed pieces and 24 native-case monuments verified and reopened.
Unresolved custom or keyed generation inputs remain unchanged.
The scalar plugin suggestion path uses a restricted read-only loan with
native registered path and UTF-16 range checks. Console/RCON live dispatch
remains a separate unimplemented route. Stock single-slot item modify and
replace now execute through the real owner and physical 779 slot frames
for admitted modifiers; unverified tag ordering remains fail-closed.

Native spawn-wave identity prerequisites: region seed retention/fork,
slot stride including empty/global, UUID masks and post-UUID RNG match
independent formulas (30 layouts per clock/fixed mode, 152 draws each).
Actual two-region planned cuts and owner admission of 229 mobs (including
rejected constructor IDs) match direct execution, canonical SHA256
2b29ff4c9d007710dedd675d14e0a0819491ca4944491ecb7e48d6609bb27bfc.
The production global allocator/body RNG binding and actual split dispatch remain separate.

Stock owner integration now passes native item predicates into actual
`execute if/unless items entity` evaluation. Thirteen native command rows,
counting, nested execution and real read-only owner slots are exercised;
mixed-page saved ingress and unsupported predicates remain excluded.
Stock locator colors use the native team fallback, including dark gray for
a black team while an explicitly black player icon remains black, in a
two-peer encrypted ticketed world.

The active stock recipe owner now receives the same authenticated catalog
as initial presentation. Two encrypted synthetic peers exercised native
learned-to-seen packets and a real command grant; independent existing and
fresh player recipe-book NBT survived save and reopen. This does not claim
official-client or complete gameplay replay.

Native regional construction now binds the shared cohort/replay allocator
and an explicitly seeded resident body source. 3,584 independent constructor
vectors, 229 region-born mobs and native chicken save/reopen were tested.
Canonical regional SHA256
452f266423244dfd84cbfc42e41adebb95fc0400b0b6716f47e77fe4d6937123;
default seed binding and active live region dispatch remain work in progress.

Follow-on main: `fc845b6f` includes #1492 and #1732. Java's bounded held
border admission now advances three distant real tickets without discarding
unsaved work; it is not the native renewable terrain scheduler. Historical
save admission now bounds migration expansion before allocating expanded
records, and furnace migration visits the canonical present keys in numeric
order rather than scanning empty indices. Exact migration diagnostics and
the whole native recovery path remain unaudited. Main subsequently advanced
to `297bdf2d` (#1733); Java motion/block-update changes are under review.

#1705 current-version saved maps are rendered via the public CLI using
native map colors, biome colors, slope/height shading, cropping and scale.
Three PNG views over seven real chunks, 4,608 pixels per view, are checked
against independent expected colors. Historical trim/conversion now covers
1.12 and 1.18 saved terrain, old bed and biome colors, and retrogen, with
advisory journal detection and no source mutation. Cut-region salvage and
exhaustive historical parity remain separate work.

Same-level player waypoint changes now persist exact named/hex/default icon
state, including explicit UNTRACK then TRACK and on-disk autosave. Stock
`clear` uses actual owner slots, equipment, personal crafting and active
cursor, with per-player caps and count-only mode. Custom/foreign/virtual
inventory behavior not admitted by the owner remains outside this scope.

Native item construction (opt-in seed source) uses independent body draws
for UUID, spin and motion, including explicit toss overrides and fresh
body sources on Anvil reload. 4,096 constructor vectors and 194 reloads
were checked. Default seed binding remains pending.

For #1703 the recovery preflight keeps the SHA-256 digest of old framed
slots rather than retaining each compressed old chunk until publication.
Changed decisions use exact byte comparison at preparation, and the
staged region must match its old witness before any replacement. A changed
later local region was refused while the previously completed region was
preserved. Retained old-payload state is fixed-size per planned slot;
no timed recovery acceleration is claimed.

#1733 CAL-3027: actual ticketed body/player full-block collision admission
uses exact swept-box intersection instead of the inflated enumeration
shell. Tiny motion tests cover real ground, free air, upward motion and a
blocked short displacement. Native flat/slime fast path and wider motion
corpus are still separate. CAL-3029's Java publication queue is already
drained regardless of audience; skipping serialization for empty realms
remains a further candidate.

Complete same-build Linux inventory against native `c469ddf9` on Java
`41b077e1414753bfcffe636229ce8ac099e54e2e`: **85,591/85,591**, 385
platform excluded, Vanilla 85,585/85,591. All eight disjoint 80-case feature
shards, 89 structures and ordinary cases passed, with a merged receipt-bound
report. [Report](evidence/linux-c469ddf9-41b077e1.json), SHA256
21232008615c3cefaf707941feb82989a95808a584b1d6b4213e19866981aae3,
[adapter receipt](evidence/native-c469ddf9-receipt.json). The runtime is
JDK 21 strict-math, original default perfdata setting. The report does not
attest later Java or native revisions, Windows, or playable-server parity.

#1596 stock terrain publication preserves existing entity sidecars. The
generated rows precede the original rows; enclosing custom metadata survives.
A generated empty list leaves the former sidecar digest unchanged. Physical
Anvil tests cover merge, no generated entities, withdrawn ticket, duplicate
identity refusal and repeat publication. Live provider and teleport ownership
are not claimed.

Stock item-copy commands now use a source cut before owner writes (including
the cursor and personal grid). Native hand-epoch changes and bundle selection
identity are preserved. A saved dead-player body now checkpoints while its
real stock owner is active, retains native DeathTime and event60, and can
reconnect without repeating death settlement. Full save-all flush remains open.

The map renderer uses a separate bounded positional read path for permitted
complete-root cut recovery. The normal live Anvil decoder remains strict.
Physical map fixtures are checked in all three views without modifying the
source world. Native exact PNG compression bytes and exhaustive malformed
layout parity are not established.

Native constructor RNG: snowball spread and firework life use their optional
shared body source, with level RNG draw order preserved. 258 generated and
256 reloaded projectiles, and 6,900 prior snowballs with the same saved hash.
Full default seed rollout is not claimed.

The native unsigned 256-byte permutation table is now used for NoiseLattice:
75% smaller array payload (1,024 to 256 bytes), with identical RNG and
rounding. Ten alternating fresh JDK21 JVM runs on CPU 8, five per version,
128 preconstructed lattices: median 41.256 to 39.615 ms (~3.98% lower time).
Exactly matching finite/signed-zero sample and canonical NaN witness
edc6f37cb85214ed5a11a8c160647d07c8c8e43ceef2a8757303fd97fcb2ef62
and all four TerrainNoiseTest golden hashes (3,675 grid values).
The unchanged baseline itself has varying JIT NaN payload bits, so the
benchmark uses canonical NaNs rather than claiming their raw bit identity.
No whole-server or fresh chunk throughput claim. Benchmark source is in
`java/tools/benchmarks/noise_permutation`.

Fork main advanced to `3184491e` (#1734: physics and ticket behavior).
The source keeps compiler d41d6e119a66983359184bdde464281da7c4debb and
the oracle tree is unchanged from c469ddf9. A new receipt-bound reference
profile pins the new source; this is not a claim of a new successful replay.

Stock owner work: native enchantment/stored-enchantment holder predicates
through actual execute/clear routes (22 namespace forms and 24 additional
cases). Debug block-display generation passes through detached FeatureRegion,
with exact native ordered pending block entities, POIs, marks and heightmaps
on three actual Anvil columns. Same registered owner scope remains narrow;
negative entity-display generation is not implemented.

#1671 retained breeding partners are selected by identity even after they
leave the initial search box; continuation now lasts until the native goal
timeout or invalidation. Existing Anvil owner regression validates the
retained direction, later replacement and offspring. Parent continuation
also no longer depends on the ticking set; native acquisition/section order
remains a separate task.

The final stock POI checkpoint runs after producer workers finish; the
original misses a real late repair while the candidate preserved both early
and late exact POI bytes at cold reopen. The full flush command is not claimed.

Experience orb construction and reload now use the optional shared native
body source, and column-indexed merge candidates preserve existing
admission order. 576 creations and 576 reloads across two seed profiles.
2,000 separated orb turns, six alternating JVM runs and nine warmed samples:
median CPU 56.722 to 7.067 ms (8.03x), allocation 34,968,280 to 3,299,712
bytes (90.56% less); 728,000 identical saved bytes, SHA256
4ea8dc4bb1163d60d2ff340eae70884d8461a94c26af6ef72f895230b7033ea5.
No full-server TPS or native global seed rollout claim.

#1734 CAL-3045 actual items now collide with live moving piston pieces,
neighboring extended shulker lids and tall stock geometry, while ordinary
unheld terrain remains a barrier. 60 physical item landing tests and
reloads cover 12 heights. Falling blocks and TNT lifecycle remain separate.

The native aquifer horizontal-square reuse is ported with cache invalidation
whenever the actual nearby grid changes. Direct ordered/interleaved samples
across four seeds and both RNG kinds compare 1,572,864 state/mark pairs,
SHA256 ba0797598c1940ab67a9fb90b53b4f577edeca848da9b4cbcddddbbc8c360f3b.
Ten alternating JDK21 fixed-core forks show high variation and no convincing
timing improvement; the arithmetic is source-compatible and the optimization
does not change floating point order, cell ordering or pressure math. The
benchmark is kept in `java/tools/benchmarks/aquifer_columns`.

#1698 stock tick watchdog distinguishes pacing debt from a single slow
turn: uses actual start when the scheduled deadline is already behind.
Thirty real slow accepted ticks did not report a hang; a genuinely blocked
turn was reported once after the configured timeout. Signed clock rollover
is covered. Native server crash-report policy remains separate.

Stock pending-only sculk feature markers now survive the real detached
generation path. Native Deep Dark feature schedule retains 35 marked
positions across nine columns, including 14 rows in the persisted FULL
center with exact reopen. Mixed pending/real order and live sculk ticking
remain outside this slice.

Stock potion partial predicates now match compiled base and custom effect
collections in real execute/clear commands, including inclusive ranges,
numeric flags and count/size boundaries. Unresolved tags and nested custom
contexts remain unavailable. The existing independent StockPotionTest
allowlist assertion has the same failure on the previous revision.

Seed-bound items now reproduce the admitted native terrain-only escape
from a blocked body: eight exact movement/body RNG/NBT cases plus an unheld
neighbor refusal without loads or draws. No default seed rollout, entity
collision or border escape claim.

The stock durable Anvil owner forces newly created directory entries and
new region names once, refusing a missing/replaced name before confirming
publication. Twelve storage regressions incl native byte formats, rescue
and actual late POI reopen; this is not a physical power-loss or Windows
directory-sync proof.

The native material rule 2D cache is now represented by dense column stamps
and primitive values instead of a per-column HashMap. Lazy rule evaluation,
noise identity and 3D operations are unchanged. All synthetic surface golden
hashes passed. On a real badlands chunk, six alternating fixed-core forks
had exact terrain/heightmap/fluid witness
492312988c9c94405f5213af5232c24ecff382f3d4c368a3ea19c9562377e7db.
The 158.3 to 149.0 ms medians varied across forks; whole-chunk allocation did
not improve consistently, so neither speed nor memory reduction is claimed
beyond the cache's algorithmic representation. Benchmark source preserved.

Generated stock dry and waterlogged unsupported leaves naturally decay on
the actual random-block owner; supported and persistent leaves are untouched.
Physical terrain/entities survive close, and block-drops suppression follows
ordinary loot position draws without publishing items. This is the stock
game mechanic underlying #1564; the native newer plugin guard and unbound
default body RNG are not claimed.

Stock fireworks predicates now evaluate admitted shape, effects and
unsigned flight in actual execute/clear. Existing and departing grouped
player journal families retain the immutable owner capture tick rather
than the later disk execution time. Interrupted saved player replay stays
byte-exact. External-to-inline Anvil replacements fence obsolete sidecar
names in a batch; no added sync on ordinary inline-only replacements.
Static ordering and physical reopen are tested; no measured syscall claim.

Existing item/orb owner applies the native block movement factors, with
exact soul-sand/honey/water/bubble and ice landings. The thrown snowball
now loads signed initial frozen metadata and saves canonical positive
values only: 18 physical rows. Live powder/fire contact and arrow/boat
lifecycle still remain separate.

Structure-enabled End terrain resumes only when saved starts/references
and procedural center influence are proven absent. A physical fixture
with 225 chunks retains identical 17,707-byte FULL output and every one
of 224 neighbors. Actual saved-structure placement remains guarded.

Native horizontal climate cache is scoped to eligible proven literal or
shifted-XZ roots, retaining per-query depth and exact last-leaf order.
90,426 direct target and biome comparisons over seven settings, two RNG
kinds and edge coordinates; exact BiomesOracle and 49,152 packed/scalar
leaf choices, SurfaceOracle and CarversOracle. Six fixed-core alternating
JDK21 forks, 24 chunks of ordered quart sampling: median 83.211 to
75.044 ms (~9.81% lower), identical measured scan allocation 3,615,968
bytes, plus a lazy 56KiB cache per resolver. Same exact biome digest
efe6f397104e7b144c47cd1f8af913de8f6f35b2a8918e34ff518dc1618f7a99.
No raw climate probe change, full chunk or TPS claim.

Fork main then fast-forwarded to \`9f1f04c6\` (#1736), which changes only the native stack-depth tooling, not the runtime source or oracle tree. The last runtime replay remains pinned to its actual \`3184491e\` receipt.

Complete Linux same-build result against native `3184491e` on Java
`f5e2a4f69b51ce752a0c4f598765ad5d0d217cd2`: **85,591/85,591**, 385
platform excluded; Vanilla 85,585/85,591. All 640 feature cases in eight
disjoint shards, 89 structures and ordinary inventory passed. JDK21
strict-math, explicit disabled perfdata for all shards. Merged
[report](evidence/linux-3184491e-f5e2a4f6.json) SHA256
62b7ce305ca0bb90066da8708689e7779a897d9fb61b1cb3f45617483f076d03 and
[native adapter receipt](evidence/native-3184491e-receipt.json). Does not
attest newer Java builds, Windows replay, or playable-server parity.

#1647 stock live chorus growth now uses native vertical and branch order,
flags and connection updates, strict age transitions and actual level
events. The physical Anvil owner test covers branch across a chunk boundary,
duplicate direction and unavailable target; custom tags, newer plugin
guards and unrelated native changes remain outside this subset.

Ordinary player bundle selection and active cursor commands now exercise
the real stock owner: ephemeral selection toggling/repair, admitted
inventory/menu slots, exact cursor-only updates, actual item replace/copy/
modify/clear route. External container-owned bundles and marker sidecars
are still separate scopes. Older unrelated projection baseline failures
remain unchanged.

Native bubble-column projectile impulses are applied to stock snowballs,
including first-tick full body contact and bounded axial motion in held
terrain, with exact seeded position/motion/rotation and physical reload.
General diagonal/mixed traversal, particles and full thermal transitions
remain separate.

Current stock ticket owners now create absent native empty ticket data and
save newly admitted level-30 portal tickets with timers. Native fresh
payload, expiry, stale refusal, unrelated retained records and cold replay
are checked. Unsupported ticket types and custom providers are not claimed.

Native uniform biome section/cell fast path is ported in TerrainHandoff.
The exact disk/packet witness for uniform, one changed neighbor quart,
and random three-biome sections is
b5666d501b2c491cdd7b181d622926081ee7f4185c04b452981e5733f27faabf.
After separating the original all-mixed fallback to avoid its allocation
regression, six alternating fixed-core JVMs had uniform handoff medians
9.232 to 5.500 ms and one changed corner 9.073 to 2.231 ms. Samples varied,
with no full chunk or TPS claim. The fully mixed path has approximately
1.3 KiB additional local scratch, not duplicated palettes. Direct native
TerrainHandoff and wide terrain/storage regression hashes remain exact.

Native CAL-380/381 stock bamboo growth now uses the actual random/block
owner with native height, leaf and thickness transitions, light gate and
random draws. Physical saved-terrain regressions and existing chorus
growth passed; custom tag/guard and arbitrary survival behavior are not
claimed.

The native compiler's release publication did not complete, but its Linux
and Windows x64 packaging jobs succeeded on Calx CI 51186172418. The
cross-platform workflow now selects the exact runtime reference 3184491e
and installs the verified public compiler/toolchain artifacts, checking
both GitHub's outer digest and fixed nested SHA-256 values before extraction.
Linux artifact 17602548646, Windows artifact 17603941765; the Windows
compiler and LLVM archive hashes are 9019f8299dfe4305131a467f28fe5ec4b1f8494abbea4fb26f4b6cbda7ad358f and
fc3b075b55732dc4cb46641ce5fc53302e564f3ad2bee205eb7c4e91aa938202.
Windows keeps only LLVM tools/resources to retain the native MSVC target,
as in the upstream installation action. All replay shards record disabled
JVM perfdata. This configures the new exact Windows validation; it is not a
claim that the hosted run has succeeded.

#1671 production boolean block collision queries now stop on the first
qualifying contact using the actual owner traversal; movement requiring
the full ordered contact set still gathers it. The test observes 27 instead
of 80 block reads for the first collision, exact old-contact/new-contact
continuation and full traversal on a miss. Player movement and live fall
advancement regressions passed. No broad collision or latency claim.

The native heightmap prime loop now uses section-level occupancy and
uniform fast paths plus pending six-map masks with bounded per-thread
scratch. 1,024 exact map cases over all 64 mask combinations, >64 sections,
mixed states, stale unmatched values and nonzero packed padding. Six
alternating JDK21 fixed-core JVM forks: medians 14,454 to 1,973 ns all-air,
60,190 to 8,387 ns uniform stone, 11,892 to 6,250 ns mixed, and 10,337
to 5,724 ns sparse worlds; median allocations 88 to 32 bytes per prime
in the measured hot runs. Exact output witness
7993228dd7641264e27f2581545d76c6e6f6ba8a4a1897a34e28fe3106177269.
Samples varied under shared load; no server TPS claim.

Stock offhand commands now preserve held-slot identity and physical
menu synchronization for admitted silent equipment. Native per-player
equipment sound and broader gear/plugin events are outside this scope.

Single-file stock saved-data writes now preflight the existing target,
refuse stale/read-only replacement, preserve byte-identical files, and
make the replacement name durable. Actual schedule/map no-op and cold
journal recovery tests passed; grouped level.dat backup policy remains
separate.

Native bright-monster idle accounting is now bound to the stock owner:
64 exact light-formula rows, actual NoAI and active residents, native
seeded blaze idle expiry with deletion on tick 302, independent movement
and spawn-light regressions. Complete native AI goal random order is
not claimed.

Stock vines now follow native spread_vines, density, direction, exact
random draws, roof and corner inheritance, physical Anvil and cross-chunk
static stock support. Bamboos and chorus remain green. Moving/custom
supports and newer plugin guards are not claimed.

Personal 2x2 crafting slot commands now reach the actual closed stock
owner: duplicate native result publications before ingredient updates,
actual oak/birch recipe receipt and crafted statistic, and admitted bundle
selection. External 3x3/crafting grids and custom pack restrictions remain
separate.

Grouped stock world saves now admit writable targets before primary and
backup moves, preserve identical clock bytes/timestamps and reject stale
witnesses, retaining level.dat backup rotation and cold journal recovery.
Physical stock shutdown with existing ticket state passed. This is not a
physical power-loss test or a claim of every provider.

Native blaze water/rain environmental damage reaches the actual resident
owner with pre-travel water and post-travel rain, ordinary damage cooldown,
resistance/protection and death semantics. 209 physical Anvil state rows
and 11 targeted suites matched; no full environmental effect/plugin claim.

The native local palette pack remaps original slot indices with primitive
arrays and merges duplicate registry IDs in first-cell order. Global
fallback remains unchanged. 120 exact duplicate/stale/wide/local/global
cases and unchanged wire bytes. Six alternating fixed-core JDK21 forks:
17 local slots median 107.406 to 47.992 microseconds (allocation 159,200 to
27,416 bytes); 128 slots 100.449 to 25.240 (174,800 to 39,392); 256 slots
95.476 to 25.285 (187,776 to 46,240). Four-slot allocation fell from
158,368 to 26,912 bytes, but timing did not improve. Global control
unchanged. Exact packed SHA256
5525651de088b7caca959a7f9e595b323fc6b9afea8f19bf393ae8f0a79c89bd.
Actual handoff/wide storage golden cases also passed. No whole-server TPS
claim.

Stock terrain spreading now uses live native grass/mycelium/nylium rules:
ordered draws, snowy state, light occlusion and water checks, exact flags
and physical cross-chunk Anvil transitions. Custom tags and plugin guards
remain outside this subset.

D2620 recovery rename retry now recognizes Windows access denial and the
NIO sharing/lock reason, with 4 retries for moving root journal logs and
20 before final archive retirement, at 250 ms. Missing sources and
unsupported atomic moves are not retried. Physical interrupted recovery
and injected retry/interrupt cases passed on Linux; native Windows
sharing behavior and localized OS errors are not claimed.

Native map creation publishes the index and new map behind one exact
family journal witness in index-first order, retaining actual cached ID
preflight and read-only refusal. Physical interruption on either side
restores byte-identical index/map and incremented next ID. Provider
records and inventory+map atomicity remain unclaimed.

Native plain physical item command ranges now admit hotbar/inventory/
container providers: replace stops, fill cycles, override supplies empty
remainder, and modification uses the actual stock owner with one batch
broadcast. Filtered/mixed or external owner ranges remain separate.

#1587 live overload warning now distinguishes a wall-time gap after
the most recent turn from accumulated in-turn pacing debt, retaining
native throttle and rounded completed-turn count. A 52 ms turn followed
by a five-second pause produces zero blamed turns; actual tick owner logs
the warning instead of dropping it. Detailed slowest-phase attribution
is still outside this slice.

Primitive block light FIFO candidate was tested against exact official
witnesses, 338,583 dequeued entries and full nibble bytes. In measured
alternating forks, it reduced allocation ~48.8% but raised median time
~10.5%; not merged. Keep the existing faster workload until a better
primitive loop is demonstrated.

Hosted cross-platform gate [51433786790](https://github.com/gustavominions/calcite-java/actions/runs/51433786790)
completed 22/22 jobs against Calx 3184491e and Java fa11a007. All
85,976 unique inventory cases pass: Linux 85,591, Windows 85,556. Six
Vanilla reference differences remain on each host, not Calx divergences.
[Verified CI log summary and artifact receipt](evidence/hosted-cross-platform-3184491e-fa11a007.md).
This is inventory parity, not whole-server behavior.

Stock animal parent and breed acquisition now use a live owner-maintained
native species/section index, with signed section order, exact stock
acquisition boxes and native equal-distance tie rules. Actual accessible
FULL terrain is not confused with entity-ticking state. Held partner and
parent identity are separate from fresh acquisitions. Physical fixtures
cover 14 scenes and 144 lookups through 66 unloads/reloads.
On 6,272 animals over 64 turns, six alternating JVM forks: median CPU
573.702 to 157.535 ms (3.64x), 402,432 identical saved bytes SHA256
520d83332e0c5e318f04033f660d219476b944b27e798e7e643c30751f4064cd.
Allocation increased from 3.188 to 4.202 MB (+31.8%), so this is a CPU
tradeoff, not a memory claim. No other species, custom/plugin visibility
or region-worker scope is inferred.

Stock live mushroom spreading now follows the native five ordered walks,
same-species neighborhood cap and survivability tests, with stock held
chunk ownership and physical Anvil replay. The accepted animal damage
path also clears in-love ticks for the five ordinary stock breedable
species, including accepted zero/absorbed/resisted damage, retaining the
love cause; rejected damage remains unchanged. Stock command storage
caches first-read namespaces under the exclusive saved-world owner and
uses journaled saved-data publication for mutations. Unknown formats and
stale writes are refused; provider-backed custom saves are not covered.

The stable stock light-drain read cache replaces repeated owner map
lookups only where chunk identity stays fixed within a drain. Replacement
between drains is covered by exact nibble comparisons. A deterministic
19,631-dequeue benchmark with six alternating forks measured 22.849 to
19.831 ms median, with higher measured allocation. The cache is cleared
after each drain and is not used for dynamic arrival owners.
[Benchmark](../tools/benchmarks/light_read_cache).

Parked saved tick chunks now defer membership index creation until actual
queue mutation/unpack, rather than allocating a hash table at registration.
The cold-chunk benchmark preserves all 64,000 saved tick entries and
measures 6,310,968 to 1,631,708 allocated bytes (74.1% reduction).
[Benchmark](../tools/benchmarks/saved_tick_membership).

Native static fluid-face packing is now used in actual live fluid wall
queries, only for checksum-pinned geometry and registry identities;
52 dynamic offset states retain the positional geometry. All 677,376
static shape-pair/direction cases match the original geometry, and
dynamic fallbacks are checked in both orders and positions. The
100,000-query isolated A/B replay measured 46.705→0.533 ms median CPU
(87.7x), 133,590,576→56 allocated bytes; identical checksum.
[Evidence](../tools/benchmarks/fluid_faces).

Stock thermal random ticks use native block-light thresholds for ice
and snow with the actual realm's stock evaporation rule, ordinary loot
reservation and fluid update path; the native game-event callback is
not claimed. Stock zombie sunburn uses the pinned dimension environment
and native f32 random threshold after travel, including burning-time
attribute scaling; damageable helmet and full freezing transitions
remain separate. Loaded ordinary chests and barrels now support the
stock item-command range and source/target operations through actual
owners, with exact saves and open menu updates. Stock scoreboard data
is published through the same durable saved-world journal owner.

Stock uniform flat spawn selects one adjusted-layer column and uses the
original, height-capped layer count as native fallback. Variable flat
worlds retain the 121-chunk spiral and use the same fallback rather than
noise height 64. An actual uninitialized saved superflat water-only world
now persists (8,-61,8), with existing Anvil files unchanged. Ordinary
copper oxidation covers 12 non-block-entity single-block families,
counting all 15 stock families in neighborhood ages; exact float RNG and
properties preserved. Eyeblossom random and scheduled transitions use
the live dimension clock, native ordered propagation, particles and
sounds; game-event dispatch remains separate. Sheep color breeding uses
stock two-dye recipes and the actual level RNG for all fallback draws.
Stock disk NBT reads preserve the native bounded named-root behavior,
stopping at the complete root; strict network/chunk readers remain on
their original EOF validation paths.

The native LZ4 char-offset table candidate preserved eight exact native
streams and the complete synthetic NBT benchmark digest. Per-corpus
allocation fell 8.6%, but CPU median increased 3.397→5.467 ms; keep
the original int table. [Reproduction](../tools/benchmarks/lz4_table).

The fork's main is now synchronized to upstream `1ff64c52` (#1737),
one additional native commit after tooling-only `9f1f04c6`. Its ordinary
gameplay rule changes and remaining source correspondence are under review.
The hosted 3184491e reference receipt must not be presented as verification
against this newer revision.

Further source review annotated 26 frozen-window rows, with verified
partial scope for native demand-based targets, whole-owner resident
turns, path/kin lookup, stock region failure handling and retained
unsupported entities. The frozen window now classifies the 132 native
commits as 1 covered, 48 partial, 83 still review. Stock analogs that
do not implement the native change remain review. This is a source audit
status, not a server behavior percentage.

The actual saved below-zero retrogen biome owner now retains all five
native cave types below zero, uses each old quart at Y=0 for other
negative-Y samples and preserves each original nonnegative quart.
Already-completed old noise biomes are preserved even if their later
upscaling is rerun. Four physical Anvil-to-resume cases compare 6,144
quarts; the previous source fails the sulfur-cave assertion. The
generation input files remain unchanged before actual publication.

Ordinary saved invisibility now affects stock kin acquisition and
tracked effect expiry/hidden chain. Resolved hopper/dispenser/dropper
item commands use their native slot/analog owner behavior. Column plant
survival schedules one-tick support rechecks with actual drops on
removal. Committed player statistics migrate the valid legacy-name file
to UUID, retaining exact physical bytes and grouped recovery.

Carver invariant arrays produced exact native fixture masks and lower
allocation, but higher measured CPU: not merged.
[Experiment](../tools/benchmarks/carver_hoist).

Twenty further source rows have explicit review notes. Conservative frozen
native ledger: 1 covered, 52 partial, 79 review. The 131 unresolved rows
are a source-audit scope, not a count of missing Java files. No new
behavioral claim is made merely because a stock analog exists.

For upstream `1ff64c52`, the ordinary furnace output recipe-award owner
now grants known saved recipes (including non-cooking ones), consumes
fractional experience RNG only when required and publishes per-recipe
physical experience orbs. Actual stock station, recipe book, item/orb
tracking and Anvil reopen fixtures cover the admitted behavior;
recipe-crafted advancement and furnace destruction remain separate.
The rest of the new commit is not claimed as ported.

Native natural maturation adjusts the actual stock animal body to free
space using exact collision geometry and live border, dirtying both
columns if crossing. Growing plant topology now handles actual stock
neighbor transitions, tip age, cave-vine berries and kelp water
restoration. Existing saved stopwatches are attached to the active
monotonic loop and save/journal owner, excluding stopped downtime;
command operations are separate. Shared climate math now uses the
same pinned float temperature calculations for surface generation and
live rain, correcting frozen-ocean and high-altitude classifications.
A real rain-fed frozen-ocean farmland fixture distinguishes the two
adjacent outcomes and verifies persistence.

The same growth-room relocation is also used when sheep mature through
ordinary grazing before travel; eight additional physical cases cover
forced age signs, grief-enabled/disabled grass consumption and
cross-column persistence.

New hosted native-full gate [51442500758](https://github.com/gustavominions/calcite-java/actions/runs/51442500758)
completed 22/22 jobs against `1ff64c52` and Java `bc4df183`. The
sealed 85,976 unique inventory cases remain 100% native on Linux
(85,591) and Windows (85,556). Six independent Vanilla reference
differences persist per host. [CI evidence](evidence/hosted-cross-platform-1ff64c52-bc4df183.md).

Native chunk level local intrusive FIFO now uses a lazy bounded grid
with ordered spill to the original queue and re-entry only after full
drain. Four native fixture hashes and four complete Java observer-trace
digests match; warmed local graph replay measures 3.445→2.343 ms CPU,
4,187,160→2,980,624 allocated bytes. Mixed timing is inconclusive,
allocation reduced. [Benchmark](../tools/benchmarks/chunk_level_grid).

Ordinary crop/stem survival and facing fruit reversion, stock furnace
slot changes through the live menu and exact input-reset condition,
stock zombie sun helmet wear/break for fully projected ordinary heads,
and stock stopwatch commands and scoped predicates now use actual
owners. Precipitation chance rolls and LCG position advancement occur
before section random ticks; actual dry freezing and warm/cold
cauldron handling use the shared level climate and RNG. Snow stacking
and entity push-up geometry are still pending; unheld valid-range
neighbor reads do not fabricate air.

Additional ordinary stock owners: valid brewing stand command slots
and actual recipe progression, resolved shulker inventory saves
(including the native absent Items field when empty), paired pitcher
crop/cocoa shape survival, and covered farmland/path scheduled
conversions. Actual dropped-item restitution uses native pre-drag
contact and nonliving restitution rules; six native falling
checkpoints and 16 physical contact cases are independently checked.
First snow-layer placement now uses pinned ordinary static support
facts and the live accumulation limit; exact higher-layer displacement
is still a separate owner integration.

The fork main is synchronized to `6dcf75e8` (#1738), which changes
plugin CPU time accounting; the existing Java instruction-fuel contract
is not claimed equivalent. No resource budget weakening is implied.
The oracle corpus paths remain unchanged; its source profile is
separately pinned for the next hosted gate.
