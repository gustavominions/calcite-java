# Upstream delta: 6dcf75e to 0a957126

This inventory tracks the **112** original Calcite commits added after the
previous native main synchronization at `6dcf75e82372b44e2650dee6a5202024a3050121`,
through `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`. The fork main and Java-port
native history have been synchronized without replacing Java code. Merge
`d811c22cdf6cbc5def4f62ce8327b14e08755141` preserved the exact Java subtree of
`05356a51c730822af26bcc3703653ee54afeb6be` and the original native source
subtree of `0a957126`. The native history is 112/112 synced, not 112/112
Java behaviors implemented.

The [machine-readable inventory](upstream/0a957126-delta.json) contains
all hashes, titles and touched file paths. Path-based triage counts 91
commits with non-test `src/` changes, 15 primarily test/CI/oracle commits,
3 documentation-only and 3 other. There are 1,048 distinct touched paths,
including 480 under `src/`. A source commit can touch multiple behavioral
areas, and a test can expose a behavior already supported. These categories
are not a feature denominator or a percent of functional coverage.

## Port sequence

1. Map each native change to existing Java behavior, an uncovered change,
   or a native-only implementation/detail requiring no equivalent. Record
   actual tests for already-supported behavior, not just matching names.
2. Port saved-world/lighting semantics, retrogen and custom state/property
   behavior, data migration, custom feature binding, commands and plugin
   interfaces through the appropriate existing owner boundaries. Avoid
   advertising native ABI versions or features not implemented.
3. Validate exact sealed output corpus and focused positive/negative
   functional tests; keep unsupported cases explicit. Do not confuse
   source merge, compilation or inventory coverage with live parity.
4. After functional port review, integrate the resulting Java changes into
   `perf-hot-paths` while preserving verified performance work. Measure
   the same current Calx inputs/outputs, hardware and warmed independent
   forks before optimizing further.

The performance target is Java elapsed median at or below the matched
native result. The previously measured pre-surface two-case sweep was
Java 19.063 ms vs current native 10.603 ms (all frames exact), so a 10 ms
reduction targets about 9.063 ms. This number is an explicit goal, not
an achieved result or a server TPS measurement.

## First validated slices

- CAL-2676: detached typed custom block state codec and template facts/shape boundary (not full mod loading, live ABI or negotiated custom client support).
- D2619: configuration parsing and explicit CPU fallback only; GPU backend still missing.

Both commits remain partially attributed in the inventory; no new native source commit is marked fully ported merely because one supported slice passed.

## Second validated slices

- CAL-2676: explicit custom client block-entity projection, owner-local
  feature site and ordinary selected-pack binding, and detached given-data
  migration. These do not implement plugin admission or live dispatch.
- CAL-3228 (#1830): existing slotless container migration independently
  verified against the native fixture.
- #1848: drain eligible READY light before required halo/self retirement.
  Byte-exact explicit-completion control and write-refusal retry; the full
  native split-worker scheduling implementation is not claimed.
- CAL-3129 (#1851): late-save level-34 rehold tested for absent and persisted
  spawn-stage content. The original Java behavior is retained.
- [ABI and QA audit](JAVA-UPSTREAM-0A957126-QA.md) inventories all 112
  commits and logical ABI rows without equating declarations to support.

Six focused tests passed together on the integrated candidate, including
physical Anvil reopen and actual FULL wire projection. That is not an
exhaustive integration suite or a full source-port percentage.

## Third validated slices

- CAL-2676: detached typed item and entity declaration fields, all 1,686
  stock item IDs and all 163 stock entity templates. Native 489 f32
  dimensions and 2,619 serializer indices matched. No live custom data codec.
- CAL-3259 (#1828): the source dimension's generator seed is used by the
  live command owner, including nested execute-in. Dynamic plugin world
  admission and live initial-animal/slime/trial RNG paths remain outstanding.
- CAL-2497 (#1744): read-only saved-world terrain slice rendering validated
  in 32 cases and 20,348 independent pixel comparisons. Generator rendering
  and 3D remain separate.
- CAL-3246 (#1835): detect old split Nether/End saves on actual cold
  startup, with independent warnings and no mutation or auto-migration.
  The focused tests passed; unrelated broad SavedDataMigrationTest has an
  identical preexisting duplicate scoreboard slot failure on the base.
- Six website/guide/native-stack-only commits are tracked as synced
  non-Java changes, separately from functional reviews.

Integrated seed, declaration, saved-renderer and startup tests passed.

## Fourth validated slices

- CAL-2676: ordered custom block declarations, typed predicates and
  per-state fact overrides tested on ten mixed-radix rows and 4,096 actual
  reordered Anvil cells.
- CAL-3059 (#1785): oversized collider section constraints integrated into
  the movement and orb paths. Remaining mob/ticket changes in the same
  upstream commit are separate.
- CAL-3249 (#1817): existing source realm-support reset verified against a
  new regression for disjoint origin/destination chunks.
- CAL-3243 (#1821): bounded interrupted below-zero retrogen, 1,588
  below-zero changes, 81,920 preserved original blocks, 224 unchanged
  FULL neighbors and byte-identical 50,146-byte FULL output after a
  physical FEATURES-stage restart. Broader neighbor lifecycle remains open.
- #1741 and #1753 are explicitly audited gaps in absent live creaking,
  sculk and mount/passenger owners, not successful ports.

## Fifth validated slices

- CAL-2493 (#1742) and CAL-2497 (#1744): offline stock-normal generator
  map/slice and bounded six-root Overworld density render; 6,144
  independent native pixels and 900 density colors, actual generated,
  lit and temporary Anvil owner. Plugin generators and scheduler checker
  remain separate.
- #1780: 17 native coordinate completion cases, local-coordinate exact
  raw doubles, five actual saved-world owner edits and Anvil reopen.
- CAL-3121 (#1751): missing primary metadata recovered only from a valid
  matching backup and pending journal level replacement. Marked startup
  and private-copy paths tested; conservative refusal for unknown data.
- CAL-2864 (#1779): external chunk durability before reporting success;
  real denied directory fence reproduced, 3,145,728 bytes preserved.
  Full non-durable region-cache journal lifecycle remains unported.
- CAL-3047 (#1797): one client brand per local configuration/play epoch,
  duplicate rejection and fresh reentry. No authentication, external
  network, or native tick-side mod-list batching changes.

## Sixth validated slices

- #1785: actual player advancement owner calls location checks every 20
  player ticks (all 68 stock criteria), and resting dropped-item landing
  settles exactly once with the owning level's RNG on farmland. Existing
  physics, structure-piece/biome, equipment/ground-support and persisted
  claims tested on real Anvil.
- CAL-3142 (#1764): metadata durability retries directory sync only,
  without rotating or renaming a second time, and refuses an uncertain
  publication. Actual denied directory fence, ten attempts and exact
  backup/primary preservation.
- #1808: 39 scalar completion native witnesses, for game mode, anchor
  and time units. Existing command-tree permission bytes stay unchanged.
- CAL-3208 (#1814): bounded valid oversized terrain fallback, strict
  saved-newer comparison and durable marked archive. Plugin deletions
  remain outside current Java owner.
- CAL-2498 (#1767): 3D saved world camera/outline/ray sampling, 37,840
  stock state IDs, 2,434 boxes, 100,000 pixels and 3,000 independent rays.
  The actual saved Anvil test emits repeatable PNG bytes and never writes
  source data; generator scenes, block filters and overlays remain open.

## Seventh validated slices

- #1785: exact XP orb fall persistence and farmland owner RNG, one-shot
  honey event 54 and slide sound, and bounded live zombie target retention
  and resident melee settlement. Current supported resident species only.
- #1808: 47 exact named argument fixtures, open-dimension lookup,
  world clock IDs and waypoint named/hex color. No permission tree changes.
- CAL-2498 (#1767): stock generator scene uses the same private generated
  Anvil and scene camera. Compared 7,680 pixels derived from independently
  generated native raw blocks/biomes; block filters and overlays remain.
- CAL-3267 (#1838): five actual JVM interruption points during oversized
  journal archival, original files and region before-image exact.
- #1745: optional compaction startup refusal no longer invalidates a
  completed durable batch. Actual saves during refusal and exact cold
  recovery; ambiguous new journal still fences.
- CAL-2829 (#1755): bounded 8 MiB ordinary journal rewrite frames and
  oversized singleton, exact order, sequence and complete/torn recovery.
  The full native streaming/async/provider mechanisms remain separate.

## Eighth validated slices

- #1785: blaze resident hurt-by/alert retention, real projectile volley
  and melee using existing owner and damage attribution.
- #1767: name/tag filters shared across saved and generated 2D/3D, with
  all 318 stock tag lists checked; 7,680 native raw-derived filtered scene
  pixels exact. Structure overlays/selection remain separate.
- #1808: 45 exact material suggestion cases against current Calx builtin
  state and item registries, two 1,000-ID capped lists, real block state
  completion and Anvil reopen. Additional unsupported NBT/components and
  argument categories remain untouched.
- CAL-3207 (#1815): the current cold-only uncertain-save fence tested
  with real directory force failure and 1,102,494 exact recovered terrain
  bytes. Native hot restart, external supervisor, asynchronous region
  save inbox and pending player snapshot owner gaps are explicitly
  documented in [lifecycle audit](JAVA-UPSTREAM-LIFECYCLE-AUDIT.md).
- All 1,089 Java production sources and 861 test sources compiled before
  this batch's final material/regression additions; all added/changed
  classes subsequently compiled and focused tests passed. Not a claim
  that the complete regression suite has run.

## Ninth validated slices

- #1785: ordinary dry, flat residual corpse travel across loaded
  chunk seams; exact clamp/friction/gravity ordering and saved death
  count, no additional body-RNG draw. Broader travel subset remains.
- #1767: saved-world structure overlays and nearest structure selection
  derived from original Anvil structure starts/references, exact native
  visible and occluded stroke fixtures and deterministic PNG. Generated
  outside-owner overlay work remains open.
- CAL-1820 (#1777): exact session.lock marker no longer rewritten;
  exclusive channel ownership, longer-marker repair and real write-only
  fallback verified.
- CAL-3206 (#1809): ordinary journal compaction streams retained records
  through 64 KiB buffers. The same 43,208,743-byte journal that previously
  exhausted a 32 MiB heap now rewrites with 48/48 exact retained records;
  no performance timing claim. Corruption and source mutation fenced.
- #1689: underlying shared advance_time rule immediately publishes both
  global and locally overridden effective clock banks before feedback;
  actual saved owner test. New native ABI 1.23 remains unsupported.
- Integrated storage regression rerun passed. On the previous exact
  eighth revision, all 1,090 production and 863 test source files
  compiled; changed classes in this batch compiled and focused tests
  passed.

## Tenth validated slices

- #1808: forty native target, item-predicate and boolean rule
  completions; all 128 current stock particle identifiers and capped
  1,000 predicate candidates, exact packet and actual owner/codec checks.
- CAL-3119 (#1839): initial world generator settings made durable before
  level metadata, complete staged world publication also fences its
  parent directory. Real directory-force refusal leaves a complete
  cold-reopenable world; exact 319 settings and 353 metadata bytes
  retained in the integrated test. Retry refuses overwrite.
- CAL-3141 (#1761): five real denied-file scenarios and interrupted
  marked resume preserve original journals and recover exact terrain
  upon cold open. Full native timed retry/rollback remains absent.
- #1807 async start-time saver is a distinct absent native owner, not
  established by synchronous staged publication.

## Eleventh validated slices

- #1689: actual shared-world reduced-debug, immediate-respawn and
  limited-crafting client notifications, exact seven ordered changes
  and eight login flag combinations. Current respawn rule read; no new
  ABI or recipe-eligibility claim.
- #1785: current living-player health gate prevents stale movement
  snapshots after a lethal effect from reading blocks or changing air.
  Real lethal vitals turn, zero erroneous block reads, live control.
- #1760: save-only adjacent light survives either real ticket withdrawal
  order. Exact 27,269 reopened roof bytes, seam light 14, separate
  packet topology, nearby sky invalidation, ordinary removal and return;
  native cross-engine/bulk handoff still open. Two old golden failures
  (block and sky) are identical to unmodified baseline, not counted.
- #1775: existing ordinary held stock pause/checkpoint regression verifies
  actual two-dimension journal recovery of two missing region files,
  four NBT roots and five unique entity identities. Native dynamic
  unloaded-destination owner remains absent.
- #1689 limited-crafting also checked at the actual 2x2 and 3x3
  owner after the first recipe match, using its admitted recipe book.
  Real menu clicks cover a locked ordinary first match and special
  firework, grant/revoke/toggle and ingredient/stat preservation.

## Twelfth validated slices

- CAL-2498 (#1767): stock generator actual outside-owner structure
  selection/overlay. Physical NBT mixed-palette decoding corrected; strict
  independent native structure fixture now 11,520/11,520 scene pixels.
  All four raw dense terrain center receipts were exact (393,216 block
  and biome IDs each, 4,096 height entries). A separate block entity list
  order difference remains, values by position exact; not terrain divergence.
- CAL-2953 (#1795): cold replay explicitly reissues identical matched disk
  sectors/files before retirement, preserves matched allocation/header and
  timestamps, while normal live checkpoints remain force-only. Real denied
  rewrite retains the original journal and cold restart succeeds.
- #1790 native suggestion ties/ranges and cap1000, 2,667 choices and 23
  native rows, actual trigger source projection and refused-write rollback,
  stopwatch and recipe book stock cap.
- #1833: local pack metadata size bound, root metadata classification and
  exact data fingerprint from physical ZIP, separate from upload/store
  owner which is absent. Additional native /locate, flat-cache and
  async autosave owner gaps reviewed explicitly.
- #1785 follow-through corrects the previous scoped corpse assertion:
  actual native grounded fall settlement resets fall distance. Lethal
  calf and chicken owner turns keep age/egg timer unchanged while living
  controls proceed; Anvil reopen verified. No generalized dead-travel
  implementation claimed.

## Thirteenth validated slices

- The separate ordered block-entity owner discrepancy in the shipwreck
  fixture is fixed, using stateful native map/set insertion/removal
  semantics for real and pending generated entries, not sorted NBT
  output. Native 18/18 collection rows, 9/9 actual FeatureRegion rows
  and actual four-center witness now 4/4 strict canonical metadata and
  dense frames. No terrain or RNG change asserted.
- #1844 external provider-ended owner remains absent. Existing ordinary
  preflight refusal isolation verified at real saved owner: rejected
  terrain/player data leaves three healthy journal batches untouched;
  healthy peer/world/terrain bytes exactly recovered after cold open.
- The preceding twelve batches' 1,096 production source files and
  885 test source files plus the ordinary isolation test compiled in
  the integrated JDK21 checkout; new entity order classes compiled and
  focused feature/sculk/pack regressions passed.

## Fourteenth validated slices

- #1816: ordinary held-center stock body/item collision ignores fake
  missing-neighbor blocks as in the native shape contract; an actual
  held wall still clips, unloaded-center admission remains fenced.
- CAL-2904 (#1759): actual existing dispatcher now reports native error
  words, preserving context and earlier error on success. Active module
  callback/load reason reporting uses same status/authority. Optional
  interpreter and native CPU/fuel timing remain separate.
- CAL-3247 follow-through safely refuses matching native written-past
  recovery marks, preserving original data and the journal rather than
  overwriting newer terrain with stale records. This is not full written
  past marker replay support. Existing split archive recovery remains green.
- #1743/#1752 hot process adoption and #1805 provider time budgets
  explicitly audited as absent Java production owners.

## Fifteenth validated slices

- CAL-2676 selected-pack feature placement can now bind actual typed
  block registry facts and tags, 28,674 declared states, IDs above
  65,535, 417,534 exact stock-tag membership comparisons and physical
  named Anvil remap with reversed registry order. The ordinary stock
  server does not yet admit a live custom realm/mod ABI; no such claim.
- #1763 hot-process panic/old-flusher lifecycle, #1786 external provider
  save quota/queue and #1819 shared native interpreter wall/CPU guard
  reviewed as missing actual Java owners. No synthetic budget/gate change.
- Whole integrated compiler check after this slice's declaration changes
  passed 1,098 production and 891 test source files. Focused owner
  placement and pending block-entity regressions passed.
- CAL-3159 (#1747): actual valid local resource-pack ZIP exactly
  262,144,000 bytes admitted, 262,144,001 refused, SHA-1 and original
  publication retained. Native plugin store quota/runtime still separate.
- #1788: 34 native homogeneous command-storage edit outcomes and five
  reads, real owner 34 commands and exact 29 durable namespace batches,
  cold replay byte identity. No incompatible mutation partiality or
  unsupported filters/heterogeneous list claim, nor performance claim.
- CAL-2676 approved provider projection now uses full declared default
  properties and non-first actual defaults, with explicit representation
  checks. Physical Anvil to recipient 4,096 exact host/client cells;
  no expanded registry admission or live guest ABI.
- Related #1845 ordinary clean-stop checkpoint analogue now independently
  verifies active exact journal image before retirement, rejects two
  physically restored stale-era images and preserves data. Native hot
  restart handoff remains absent, no equivalence claim.

## Sixteenth validated slices

- #1785: free stock rocket actual landing and falling motion, persisted
  Double fall distance, neutral farmland owner RNG, no trample or repeated
  event after reopening. 22 physical cases verified.
- #1742: standalone stock generator checker now compares physical saved
  chunks and complete metadata across 1/2/reversed-2 worker schedules
  using independent generator owners. Integrated actual six FULL saves
  matched Java ordering/light/metadata and independently native raw
  terrain/biome/heights, exact ordered post/ticks/structures/entities.
  No claim of native-side light, plugin generator or live scheduler parity.
- The 15 native QA/CI/release commits were reviewed against the actual
  upstream changed-file patches in [native QA audit](JAVA-UPSTREAM-NATIVE-QA-AUDIT.md).
  This is a separate audit category, not 15 newly ported Java behaviors.

## Seventeenth validated slices

- #1788 homogeneous compound/list filter paths extend real storage owner
  operations: 33 native edit results and 11 reads, 32 native post-states
  exact. Deliberately retain all-or-nothing staged Java rollback for the
  one native partial-mutation error; exact 24 durable namespace batches
  and cold replay.
- #1785 free rocket presentation: nine exact sound/event cases including
  Silent and neutral honey landing, order before actual expiry burst and
  no replay after owner reopen.
- CAL-2676 typed block entity declaration refs and sync metadata feed
  existing approved recipient FULL projection. Five ordered types, two
  physical views and exact unchanged saves; known unsynced rows omitted.
- Existing ordinary journal owner now propagates a sticky failed append/
  compaction state into its read/frontier/close fence. Actual post-append
  directory listing denial preserves old terrain and complete new log;
  cold recovery exact. This is ordinary safety, not a native timed retry
  or provider-owner port.
- #1798 native cumulative mail queue/budget owner absent; current detached
  mail projections kept unchanged.

## Eighteenth validated slices

- CAL-2257 (#1837): actual shutdown diagnostic phases distinguish
  blocked callbacks and metadata save while the lease remains held.
  Integrated local physical metadata/backup test and actual encrypted
  synthetic cohort regressions; no timeout or save-policy change.
- #1742: all 55 named official stock density functions now supported
  with pinned local assets under three dimension settings. Two seeds,
  33 points, 10,890 exact native f32 values and 223 direct native
  rendered pixels. Native plugin/GPU roots still absent.
- CAL-2676: ordered explicit shown declarations integrated into
  approved recipient projection only with independent complete exact
  representation receipt; 8 state values and 4,096 physical cells.
- #1823 QA analogue: Java binary replay comparison batches isolate
  seven actual native-format fixture pairs while preserving aggregate
  failure on malformed, different or incomplete pairs. Single compare
  semantics unchanged. No native RNG tape/cache equivalence claim.
- SQLite online provider backup, external provider grouping, dynamic
  plugin-world snapshots, virtual menus and live frame owners audited
  as absent. Native local-file lookup/boot-cache/CPU-quota refactors
  tracked separately as `deferred_perf`, not implemented.

## Nineteenth validated slice

- #1787 actual scoreboard holder membership and iteration: twelve native
  lists, sixty-four wildcard values, 202 durable batches, growth/shrink,
  objective removal leaving holders, reset/readd and exact cold replay;
  save refusal rolls back source projection. Teams and other packet
  formats and native performance implementation remain separate.
- Additional existing runtime-owner audit
  [JAVA-PENDING-RUNTIME-OWNERS](JAVA-PENDING-RUNTIME-OWNERS.md) records
  that native default parallel-region execution (#1800) is not active
  in the current Java single-owner server. Existing policy/RNG tests
  check detached supported boundaries, not live split execution.
- Actual original source patches reviewed for #1770 (native hot restart
  rig only), #1771 (external supervisor/Windows child owner), #1792
  (native SQL), #1794 (directory admission server), #1801 (native
  held-back timing), #1802 (plugin relative movement), #1756 (deep
  sleep process), #1824 (dynamic world close replay), #1841 (plugin
  command permissions service). These owners are absent or native QA;
  native sources were synced, no Java authority or automatic update
  change and no equivalence claimed. See individual ledger rows.
- #1785 actual resident farmland landing: owner RNG draw with native
  strict threshold, volume and mob-griefing gates; supported occupants
  lifted and damage computed from pre-lift state, real Anvil reopen.
  18 stock physical cases, not crop-loot or unsupported mob claims.
- Further native runtime absence recorded in
  [JAVA-PENDING-PLUGIN-LIFECYCLE](JAVA-PENDING-PLUGIN-LIFECYCLE.md).

## Twentieth validated slice

- #1768/#1784: current stock random-tick selection and ordered RNG
  contract independently verified against actual native scan with/without
  held bits and physical saved/reloaded Java section owner. All 37,840
  flag rows, 80 four-tick traces, 15,149 block/fluid callbacks, 115
  precipitation callbacks and terminal RNG; 450,836 bytes exact. This
  establishes the focused stock selection behavior, not equivalence
  of native per-cell TickBits lifecycle, parallel cache performance,
  full plugin callbacks or other gameplay.

## Twenty-first validated slices

- CAL-2676 typed selected feature placement filters now resolve actual
  registered block names, required holder/tag lists and tag snapshots.
  Same-template unrelated blocks refuse, required missing tags fail,
  empty tag match refuses without advancing placement RNG. Nine actual
  callbacks with independent exact RNG and no-write controls.
- #1739 focused stock tracking and scheduled queue behavior: actual
  native player_steps full 35,880-row trace, 578,322 bytes exact against
  production Java tracker, plus six restored scheduled ticks with exactly
  the same native capped drain (291 bytes). Native movable cache/idle
  trim/split scheduler and other hot actor implementations still separate.
- #1789 actual stock player owner uses committed joining and dimension
  enter/re-entry order, including cancellation, respawn and transfer.
  All 29 native-derived selection rows and 57 journal batches exact.
  No extra selection authority or unsupported entity types.
- #1806 functional distance gate for five supported natural FAR animal
  types; non-FAR monster rejection consumes native selection/pack draw
  order before rejecting. 256 paired owner attempts, 502 identical
  saved residents per side, 12 physical admissions and 32 monster RNG
  tapes. Native per-cell optimization and parallel spawn order remain.

All 112 original commits now have an explicit audit disposition. The
current 44 functional-review rows contain 35 partial, eight focused,
and one existing behavior witness. The other rows have substantial
absent runtime owners, native-only QA/build or deferred performance
work. Classification is not implementation, and the broad source-port
goal is not finished. In particular no live plugin registry or external
supervisor support is claimed beyond the tested owner slices.

## Twenty-second implementation prerequisite

- Regional execution (#1800): existing Java factory now initializes a
  native Legacy level RNG per dimension and a separate low-32-bit
  position LCG from the same initializer without consuming a level
  draw. Native 529 rows of exact mixed scalar/first-weather values
  and three actual saved-world realm owners passed. Existing injected
  RNG test contract preserved. No spawn phase binding, regional worker
  mode activation, or speed claim. See the expanded staged owner
  prerequisites in [regional work](JAVA-REGIONAL-WORK.md). #1800
  remains a gap until actual ordered spawn/weather worker publication
  and source-owned state equivalent are implemented.
- #1806 complementary real stock natural spawn owner now visits
  chunk then category and retains native initial global-category gate
  across later eligible local chunks. 64 closed traces, 96 mixed
  sequences with 1,359 admissions and 16 exact cap witnesses.
  Still uses its existing production stream until native candidate list,
  shuffle and phase ordering can be bound safely.

## Twenty-third implementation slices

- #1771 local process-holder prerequisite: explicit opt-in same-JVM
  application child, normal mode unchanged. Restart only via private
  owner control after successful world save/close and process exit.
  Actual distinct child PIDs, clean/failure/crash/stop precedence,
  exact saved data and lease proof. Native public restart, port transfer,
  Windows-specific holder and deep-sleep supervisor remain.
- CAL-2676 typed named item persistence: production stock PlayerSlots
  uses shared strict layout while explicit separate declared-item owner
  persists names/defaults, refuses unknown codecs/foreign registry and
  rebinds IDs after reorder. Actual gzip .dat checkpoint/reopen and
  intact .dat_old, stock named NBT baseline/candidate exact. No custom
  stack network, live inventory or guest admission.
- #1838 matching native journal marker -all now supports a bounded
  one-journal ordinary inline case with readable existing targets,
  preserving current physical terrain and original marker/log bytes.
  Selected retained keys are persisted before mutation, resumed exact
  after interruption. Timed/mixed/empty/unsupported and changed-selection
  guards hold. No full written-past or provider recovery equivalence.

## Twenty-fourth implementation slices

- #1787 bounded stock team command owner: 78 actual native command
  outcomes, 154 exact packet bodies, 70 durable journal batches and exact
  loaded canonical state. Initial scoreboard/team snapshot now gets
  current owner state once before first Play input; later only delta.
  The implemented visual/default policy subset retains current operator
  scope; complex gameplay policies remain refused.
- #1771 held opt-in child's actual explicit local console stop/restart
  path with bounded ASCII parsing and safe one-shot refusal, normal mode
  unchanged. Two physical child PIDs and saved-world reopen, stop wins
  pending restart even while actual save owner blocked. Native external
  process-wide gate, Windows behavior and deep sleep still pending.
- CAL-2676 actual PlayerSaveFiles shared immutable inventory holder,
  stock default and explicit typed detached capture/prepare/rebind.
  Physical compressed stock bytes exact, stale/read-only/recovered and
  wrong holder refusals. No live custom item or guest approval.
- #1806 explicit ordered sendable-list natural consumer with exact
  unconditional native shuffle and subsequent execution eligibility
  (320 source-derived tapes); not bound into live phase until actual
  candidate table order and level stream prerequisites are verified.

## Twenty-fifth implementation slices

- CAL-2676 actual stock world inventory owner consumes the immutable
  codec from its own saved-world holder rather than independent
  creation. Stock initialized/click/retained bytes exact, detached
  typed named holder has no stock wire codec.
- Native timed written-past ordinary inline terrain: signed physical
  chunk timestamp earlier/equal/later selection, native marker mtime
  captured, selection and witness persisted before write (even zero
  retained records). Private copy and actual cold replay honor that
  first decision, changed/missing markers refuse. Current bounded
  one-journal slice only; metadata/mixed/unsupported remain fenced.
- #1806 actual ticketed candidate producer reads the real sendable body
  cut in tracker order, strict horizontal range and exact player
  position; full tracked count and immutable ordered list separate
  from entity ticking eligibility. Java actual history and holder
  regression passed; independent native executable still pending and
  live phase/shared stream not yet bound. No cache or speed claim.

## Twenty-sixth implementation slices

- CAL-2676 eight existing supported persistent item codecs now usable
  through explicit named-only typed save owner, native shared defaults,
  real physical typed rebind and unchanged stock named NBT. No custom
  stream codec, live admission or expanded authority.
- Native timed ordinary player UUID metadata subset uses strict physical
  FileTime comparison (equality applies; strictly later retained),
  exact persisted initial SHA-256/selection, required original before-image
  on already written resume. Copy/cold restart and 17 refused cases
  passed. No mixed terrain/files, generic metadata, level replacement
  or fallback to missing primary admitted.
- #1806 direct native DistanceManager candidate history receipt now
  independently matches all 11 table-order rows (65,833 bytes). The
  live Level sendable owner and shared RNG binding still require exact
  direct equivalence before activation; no speed claim.
- #1806 direct native Level witness finished after the isolated debug
  build: all 11 tracker and eight actual sendable list/shuffle/terminal
  RNG cuts, 87,345 bytes identical. No longer a pending executable
  receipt. Actual live phase cut remains unbound.
- #1787 visual team literal display/prefix/suffix: 14 native outcomes,
  21 exact wire packets, 11 exact durable batches, existing owner chat
  name projection and cold reopen. Dynamic components/gameplay policies
  still refused at this scope.
- #1756 existing opt-in LocalServerHolder now uses a generation-qualified
  real-process lifecycle state machine. No overlapping generations,
  stale/premature exits refused, stop precedence and unavailable sleep
  fails closed. The persistent listener/status/wake gate is still
  entirely absent; no deep sleep feature or external listener claim.

## Twenty-seventh implementation prerequisites

- Native regional owner: actual resident load/admission now separates the
  one-use ordered listing/ticking receipt from the movement/turn stage,
  validates still-current owner topology and rejects stale/reused receipts.
  Current production tick delegates in the exact prior order. Physical
  Anvil reopen digest of movement, IDs and ordered save remains exact.
  Shared spawn/phase binding and regional workers are not yet enabled.
- CAL-2676 explicit typed entity named-only storage holder consumes actual
  ItemEntityAnvil persistence, stable UUID/type names and common body
  fields. Physical mixed stock/declared sidecar and reordered registry
  reopen, stock and neighboring frame exact; stale/foreign/unknown/rider
  paths rejected. No live custom simulation or wire admission.

## Twenty-eighth implementation slice

- #1787 static objective render/name/number formats and score visual
  metadata now use tracked incremental packets and the existing durable
  scoreboard owner. Native model witness: 28 commands, 21 exact raw bodies,
  21 physical journal batches and cold replay/rollback. Dynamic components,
  holder auto-update sources, gameplay team policy and complete native
  scoreboard performance remain unsupported.

## Twenty-ninth implementation prerequisite

- Actual ticketed simulation now separates preparation, scheduled work,
  block entities, weather and finalization with single-use owner receipts.
  Old and new Java direct/separate paths match the same physical queue,
  weather and callback trace. This retains existing order, not yet native
  regional ordering; shared spawn binding and owner worker publication
  remain outstanding.

## Thirtieth implementation slice

- #1800 scheduled work now precedes aging and ready-worker admission in
  the actual world, including physical last-ticket-turn and Anvil queue
  reopen. Fresh work cannot enter the already-drained due phase.
- #1829 native directional resident cell traversal on the ordinary
  movement path, eight authored groups and 256 traces; historical
  wet/dry native regressions retained. Native fast slime, UNKNOWN tickets
  and read-air cache absent.
- #1773 departing UUID family immutable handoff before serial enqueue;
  six exact ordered journal payloads and physical recovery, fences
  unchanged. Nonblocking rejoin not implemented.
- #1753 real scheduled sensor/shrieker stock behavior, 5,760 directional
  source checks and physical queue reopen; missing attribution, warning
  and mount/cushion live flows remain.

## Thirty-first implementation slice

- #1749 actual replay input tape supports native tag 80, ordered locate
  reply/scan/read records, three exact native serialized bodies and
  malformed/out-of-stage rejection. Replay refuses unsupported live
  search before copying a world. Live locate scheduler not implemented.
- #1791/#1793 loaded fixed stock frames now provide their real comparator
  output through Anvil-backed owner indexing. 384 native directional
  results exact, physical comparator/relist/withdrawal and unchanged
  frame storage. Nonfixed simulation, map updates and entity tracking
  remain absent.

## Thirty-second implementation slice

- #1800 real phase order: weather then block events and resident motion,
  then block entities and lids/storage. Physical note/campfire recipe and
  Anvil save prove the new cooked item starts Age=0, PickupDelay=10.
  Failure fencing and legacy direct exact trace remain; player admission
  interleaving, spawn and regional worker stages still absent.
- #1773 actual autosave and departure now share a private UUID-indexed
  pending family with one-use ordered publication, rejection and exact
  retirement, retaining the existing admission fences. No early rejoin.
- #1753 actual snowball removals retain owned source attribution for 100
  game ticks, validated in 67 real block collisions and physical reopen.
  This is not a complete vibration listener, arrow attribution or warden
  warning owner.

## Thirty-third implementation slice

- #1791 actual world map owner retains raster and decorations rather than
  scale alone, supports verified stock locked copy and native blank scale,
  exact native 16 reads/49,152 pixels, grouped journal replay and original
  retained. No dynamic map tracker or live updates.
- #1816/#1829 native held air-row mask and exact counts, integrated into
  real resident collider shell and swept body checks without extra loads.
  8,568 row-range and 1,923 scalar-versus-proof owner checks, custom and
  missing body fallback. Native request-cache and fast slime not ported.

## Thirty-fourth implementation slice

- #1749 actual stock level known-only two-pass locate scan receipt:
  six ordered saved physical Nether scans, 9 native placement cells,
  exact two pass outputs and replay transport, no new chunk writes or
  tickets. Nonstock packs refused. Live unknown-starts worker and command
  staging remain absent.
- #1800 native entity-ticking-range weather table iteration at level <=31
  and held block-ready membership (not resident listing), live actual
  multi-column callbacks and independent terminal RNGs. Native detached
  DistanceManager/scalar fixture and Java owner agree across all 335
  lines and 33,604 bytes. No regional worker or shared spawning activation.

## Thirty-fifth implementation slice

- #1829 actual synchronous ordinary collider now uses native four-slot
  newest-miss FULL/load=false lookup, remembers absent result and does
  not promote hits; scope ends with the scan. 4,096 ordered direct read
  and slot comparisons plus previous 1,923 owner movements; no new
  load, UNKNOWN or cross-turn body retention.
- #1773 private lease-bound reader of actual pending departing UUID
  family, same bounded codecs, double generation and failure fences,
  sparse unresolved progress refused, physical NBT/progress equality
  after publication. No early admission.
- Additional actual stock projectile gameplay: target block redstone
  activation uses accepted snowball block ray, native source-derived
  face-distance/strength and existing 8-tick release. 3,468 strength
  checks, 11 actual collision rays, guards and physical queue reopen.
  No arrow, advancement/stat or vibration attribution claim.

## Thirty-sixth implementation slice

- #1749 actual level-owned known-only locate receipts and accepted cache,
  native READS → ANSWERED queue stage/index order; four requests, nine
  stage records over four ticks, replay in fresh physical stock level.
  Stale topology, foreign owner, reuse and mismatch refused, no added
  writes/tickets. The live packet dispatcher and unknown starts remain
  unbound.
- #1791 actual PreparedWorldPlay stock carrier tick delivers only its
  admitted ordinary locked maps to its own recipient; 4 native packet
  bodies (16,397 bytes each) and 4 silent outcomes exact, duplicate,
  rejoin, drop, peer, failed send and original Anvil unchanged. No
  dynamic drawing, decorations, frame tracking or socket E2E claim.

## Thirty-seventh implementation slice

- #1800 actual one-use natural spawn before weather, source candidates
  and listed resident preparation. Native 121-candidate terminal seed
  recovered exactly for disabled shuffle-only, partial unlisted cut
  exact derived draw count; enabled/thunder fallback remains independent.
  Physical resident age/pickup and callback order, failure fences, legacy
  native/Java fixture hashes preserved. Native inhabited time, all
  category draws and regional workers not claimed.
- #1829 living-only climbable reset with nine pinned stock tag entries,
  source contact order and four physical Anvil falls including nonliving
  and dry controls.
- Additional actual accepted amethyst projectile chime (7 raw sound
  fields/level float draws, 9 rays) and target block placement
  normalization, 7 physical placement/release publications and reopen.
  No new remote authority, stats, arrow or unsupported block callbacks.

## Thirty-eighth implementation slice

- #1748 actual stock clock/rule metadata autosave stages a one-use
  captured journal image before publishing targets; no mutable temp
  reread, preserved order and prior source fence, direct/worker byte
  equality across a real interleaved terrain save, physical failure and
  recovery cases. Production remains synchronous; native large journal
  rollover/concurrent save not yet equivalent.
- #1791 actual locked stock carrier map tracking for Overworld/End uses
  its own authoritative pose and negotiated invisibility equipment,
  54/54 native observations, 5 full and 7 marker-only packet bodies and
  42 silences exact, save unchanged. Nether rotation, raster drawing and
  frame tracker still unsupported.

## Thirty-ninth implementation slice

- #1749 actual ordinary direct operator locate structure command for
  complete held/cached-only stock Nether fortress/bastion proof.
  Native show_located component bytes match exactly, real two encrypted
  local protocol-779 clients with authenticated command routing and
  ephemeral test authority: operator same-source response, ordinary,
  nested, unknown and preprocessing-canceled commands refused, deferred
  zero-read receipt and next command healthy. Live generated starts,
  recording/replay and other locate routes remain unsupported.

## Fortieth implementation slice

- #1791 actual stock locked Nether map marker rotation uses authoritative
  saved game time from the ticking carrier's world, paused ticks and
  wrapped long arithmetic. 59 native observations, 20 full and 5 delta
  bodies plus 34 silences exact; physical world and maps unchanged.
- Additional stock lectern/catalyst block owners: native book_pages
  default/patch and f32 comparator calculation, 11,110 derived outcomes,
  192 directional signals, actual comparator 4→15, below-neighbor lamp
  shutoff and catalyst bloom release. Physical saved queues and block
  entities exact after reopen. No expanded book menu or catalyst cursor
  behavior claimed.

## Forty-first implementation slice

- #1800 actual inhabited increment per source ordered candidate, even
  disabled/not-listed, without per-turn disk I/O. Native shuffle-order
  callback and eligible origin-before-attempt proof; real physical
  metadata checkpoint, stale CAS, pinned/unpinned retirement and close
  reopen, failure fencing and independent body persistence. Local
  difficulty consumers and full thunder ordering remain gaps.
- #1829 actual living ordered web and young berry contacts reset fall
  and consume the native one-use multiplier for dry noGravity travel;
  six physical Anvil scenarios, ordered source vectors and controls.
  Full surrounding ordinary gravity/fluid travel still differs.
- #1748 actual ordinary >8MiB metadata base rollover opens unnamed
  successor while retaining verified journal, then streams exact latest
  union into named current-level journal before retirement; physical
  old/new cuts, interleaved command/terrain, refused-start fallback,
  second base and exact drain. Full native asynchronous save/dropping
  remains unported.

## Forty-second implementation slice

- #1800 actual local difficulty bound to global overworld clock,
  effective dimension moon and held inhabited time; 3,200 native raw
  scalar rows exact, physical held/missing receipt, existing Easy
  zero-special 3,072 native finalization tapes unchanged. Normal/Hard
  body RNG and regional workers remain absent.
- #1829 narrow supported adult dry zero-input airborne gravity travel
  matches source snap/move/post-gravity/drag order, 21 physical Anvil
  scenes including sticky exit/restart and NoAI stationary controls.
  No full ordinary movement parity.
- #1791 saved map banners/frames hydrated from current owner data,
  33 native observations (4 full,4 deltas,25 silence), native order,
  colors, names and stored Nether frame yaw. No live tracker.
- Additional stock daylight detector actual block-entity traversal,
  authoritative clock/weather and local sky; 184,832 source f32 cases,
  112 authentic bundle samples and nine physical state publications,
  lamp queue/cold reopen. Unsupported custom biome/player controls
  not activated.

## Forty-third implementation slice

- #1807 actual ordinary existing stock cold startup now enqueues the
  immutable first level.dat refresh on its real storage executor under
  the same lease, allowing read-only initialization before the first
  publication fence. Exact prior backup/current primary and new journal
  identity, real recovery, clean refusal fallback and ambiguous drift
  fencing, actual cohort first save. New/migrated, recorded, plugin
  and supervised paths remain separate; full startup timing not claimed.
- #1749 replay prerequisite: actual three-realm game runtime seeds
  captured in ordered Java metadata and consumed before private
  reopen; no replay entropy, native first weather timers and mixed
  draws/terminal snapshots exact. Full encrypted TCP replay remains
  divergent at asynchronous chunk publication order/batching, so
  locate recording/replay stays refused.

## Forty-fourth implementation slice

- #1800 seed-backed small fireball Body.made constructor joins the
  existing explicit opt-in resident seed source. Native ordered known
  constructors and Java two-store/player placement fixture match across
  all 69 rows and 4,299 bytes, including fresh/carried player, loaded
  family order and fireball launch/reload. Default shared activation,
  rejected/kept admission and full player/body streams remain unported.
- #1829 narrowly proven dry neutral full floor approach, landing and
  grounded rest, eight physical resident trajectories and six guarded
  exclusions. No global travel equivalence.
- #1791 stock passive unlocked maps, native non-drawing cuts only,
  34 native observations (3 full,2 marker-only,29 silence), strict
  stale raster refusal and original save unchanged. Dynamic drawing
  and live frame tracker still absent.
- #1753-adjacent actual delayed/expired/far catalyst cursor update:
  32 initial to 27 saved, 28 exact source-ordered decoded events and
  five physical NBT rows retained. Active propagation remains refused.

## Forty-fifth implementation slice

- #1811 consecutive owned metadata-only inline FULL chunk saves now
  share a bounded same-region physical pass: exact durable journal
  batch before ordered region header commit, unchanged sibling,
  stale permit/disk/epoch/lease rejection and cold recovery of three
  entries. The actual checkpoint path still executes synchronously;
  no full native region inbox or performance claim.
- #1800 existing explicit seed-backed Easy natural zombie body
  finalization retains native body stream and reinforcement/knockback
  attributes. 512 source-native scalar rows exactly match and four
  physical Anvil reopens pass; no Normal/Hard or global shared seed
  activation.
- #1829 narrow existing dry adult movement owner now retains native
  snap and f32 drag when NoGravity is set, eight additional physical
  trajectories and two refusal controls. Full movement remains partial.

## Forty-sixth implementation slice

- Actual stock pressure plate rising/falling sound edges use the
  registered native holder and correct ordered level sound seeds:
  17 types, 34 complete source-format packet bodies, weighted
  nonzero-to-nonzero silence and physical saved ticks. Corrected
  amethyst and dry sculk release registered holder wire format;
  nine full source-format packet bodies exact.
- #1791 held same-dimension unlocked map may publish persisted raster
  only when the native draw window fully clips every readable row
  (including row -1). 80 actual native cases with 60 no reads and
  20 positive requests; physical 40 maps unchanged, no new reads.
- #1829 narrow dry held stock-air ordinary adult 3D carry in exact
  snap/move/postgravity/f32 drag order; six physical trajectories,
  36 ticks and six refusal controls.
- #1749 actual opt-in ordered chunk view receipt records queries,
  arrivals and accepted coordinate batches, not raw packet bodies.
  Two local encrypted peers, eleven accepted batches/98 columns,
  303,016 bytes reconstructed from physical Anvil equal network.
  Replay of this audit refuses before copying because actual chunk
  readiness and full packet-phase order remain unported.

## Forty-seventh implementation slice

- #1811 actual ordinary region metadata pass handed to bounded world
  FIFO storage worker; owner waits for definitive acceptance and
  preserves interruption, withdrawn/closed leases, exact two-dimension
  ordered physical commit and cold replay. No nonblocking tick or read
  priority claim.
- #1800 explicit native kept-armor-stand known-root/passenger ID-only
  sequence (no body seed draw), 15 native rows and six physical
  reopens exact. Default global entity counter still unchanged.
- #1829 narrow dry neutral floor horizontal carry preserves native
  input-OnGround friction, movement, post-gravity and actual landing:
  seven trajectories/32 ticks, physical save/reopen and seven refusals.
- #1793 actual fixed-frame comparator owner uses native saved anchor
  normalization and field codecs. 1,152 native queries exact and
  original physical entity rows untouched; nonfixed tracking absent.
- #1749 opt-in authoritative FULL ready receipt, holder/epoch/order
  and durable real body. Reversed worker completion in private Anvil:
  three real publications/four exact owner cuts, late/mismatch refused.
  Two local encrypted TCP peers, 70 recorded FULL before all view
  observations, eleven batches/98 columns and 303,016 reconstructed
  bytes exact. Full packet/worker-phase replay still refused.
- Actual 15 button classes and stock lever registered sound packets,
  32 source-wire bodies exact, button actor excluded on press and
  included on release, actual persistence and native timer checks.
