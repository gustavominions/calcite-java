# Java plugin host: staged port

Baseline: ellipog/calcite at
[2246d8100a78d9ab7784a3907e5d95fb0e051c80](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80).
The Java ServiceLoader SPI intentionally differs from the stable native/Wasm wire ABI.
This is a usable foundation for migrated JVM plugins, **not** an upstream Calcite plugin runtime.

The optional [provider and registry bindings](JAVA-PLUGIN-PROVIDER-BINDINGS.md)
describe the shared ABI runtime's data registry, permission provider, custom
event host and metered Chicory factory. These bindings require explicit host
configuration and cover a subset of the upstream features.

For chunk data in ABI calls 85–87, an embedding host implements
`CalciteV1DataService.Owners.chunk(token, handle)` and returns only locations
available to that call. Without a resolver the handle stays stale. Records
follow world name and chunk coordinates, not a handle index. Call `forgetChunk`
on unload or `forgetWorld` when removing a world: session records go away,
saved records survive. This does not load chunks or grant chunk tasks/messages.

In data calls 85–87, a live player entity handle returned by `player_entity`
also names that player's records. Both owner types use the same UUID key;
the alias requires the invocation's live player directory. It does not
make cached profiles, disconnected handles or non-player entities live.

## Example Java plugin

Implement `calcite.plugin.CalcitePlugin`, build with JDK 21, and list the fully
qualified implementation class in `META-INF/services/calcite.plugin.CalcitePlugin`.
Put these attributes in the JAR's manifest:

```text
Manifest-Version: 1.0
Calcite-Java-SPI: 1
Calcite-Plugin-Id: hello
Calcite-Plugin-Version: 1.0.0
Calcite-Capabilities: events,persistence

```

The last attribute is optional, and the currently implemented capabilities are
`events` and `persistence`. `Calcite-Requires` is an optional comma-separated
list of required plugin IDs. Dependencies must be present and successfully
loaded first; independent IDs load lexicographically. Java plugins may bundle
their own dependencies in one JAR. Manifest `Class-Path` and JAR package
indexes are rejected.

```java
package example;

import calcite.plugin.CalcitePlugin;
import calcite.plugin.PluginContext;

public final class Hello implements CalcitePlugin {
    @Override
    public void onLoad(PluginContext ctx) {
        ctx.log("plugin ready");
        ctx.schedule(0, 1200, c -> c.log("global tick " + c.tick()));
    }
}
```

Operator-side startup is explicit:

```java
try (var plugins = new calcite.plugin.PluginHost(dataDir, java.util.Set.of("hello"))) {
    plugins.loadTrusted(helloJar);
    // At most once per global tick:
    plugins.advanceTick(1);
    // At server/player/world phase boundaries, dispatch structured events
    // and call forgetPlayerSession/forgetChunkSession/forgetWorldSession as appropriate.
    plugins.flush();
}
```

The host does not sandbox Java classes. The allowlist assumes operator control
over the exact JAR inputs and should never point at unreviewed downloads.
A separate class loader prevents accidental dependency sharing; it does not
isolate JVM privileges or enforce CPU or memory consumption. A slow
callback is flagged **after it returns**; a hung callback cannot be preempted.
Use a separate process or a metered runtime before accepting untrusted plugins.

## Implemented and verified

- Explicit manifest version and trust check before loading classes, real
  ServiceLoader discovery, dependency ordering, lifecycle and closeable loaders.
- Early/Normal/Late/Observe event priorities, an exact live callback context
  checked for thread and expiration, cancellation and uncancellation by
  permitted handlers, defensive byte copies and rollback on failures.
- Global single-shot and recurring tasks, deterministic order and ownership,
  bounded staged writes, persistence per global/player/world/chunk owner, and
  explicit player/chunk/world session invalidation. Persistent snapshots are
  Java-only and atomically replaced; not synchronized with Anvil saves.
- Default advisory wall-time limit and a rolling fault window that disables
  repeated failures and stops dependent plugins. Native heaps, CPU/fuel,
  tick-phase/region ownership and the original full transactional gameplay
  surface are outside this slice.
- Read-only legacy bundle validation of manifest, ZIP path rules and build
  discovery. It neither extracts executable payloads nor verifies signatures.
- `CalciteV1Catalog` generated at the pinned schema's SHA-256: 199 function
  declarations, 58 event declarations, 15 providers, plus handles, status,
  capability and feature bits, and five lifecycle export declarations.
  `CalciteV1` ports wire bit layouts and call-gate ordering. A passed gate
  indicates admissibility only, not a Java implementation. `CalciteV1Core`
  additionally ports thirty-eight calls (IDs 0–9, 12, 25–29, 31, 33, 36, 38, 51–52, 66–70, 74–77, 85–87, 135, 170, 174 and 196) in a standalone
  byte-array adapter: ABI version/capability queries, invocation I/O, strict
  UTF-8 and log quotas, a reserved read-only scratch target map, and stable
  retained-result retry. This is not an
  advertised full ABI core feature. An [optional Chicory prototype](../optional/chicory/README.md)
  links the 11 non-world calls for small fixture guests; it is disabled in the normal server.
- The standalone `chunk_at` and `chunk_nbt_read` paths can use a trusted
  `RegionScheduler.Turn` snapshot. World and chunk ownership are checked before issuing
  or reading stable generation-1 chunk handles; full chunk availability and serialized NBT
  availability are separate. The host supplies the loaded snapshot and owns the directory.
  Issuance is thread-safe, but the first-seen order of simultaneous registrations is not promised
  for replay; the coordinator should carry an explicit stable directory order.
  The reader emits named-root Anvil NBT with
  `ChunkNbtDocument`, uses scoped raw scratch handles, and charges an 8 MiB cumulative
  per-invocation quota. Free and call expiry invalidate handles; free is not a budget refund.
  No I/O, default server callback registration, new chunk tickets or automatic guest authorization is added.
  `CalciteV1ChunkScratchTest` covers this path, including invalid/foreign handles and the
  [original-host reference](../optional/chicory/fixtures/reference/CHUNK-SCRATCH.md).
  `CalciteV1RegionChunkTest` uses two actual Java scheduler actors, including an ownership handoff,
  and [compares ABI behavior with upstream](../optional/chicory/fixtures/reference/REGION-CHUNK.md).
- Stock `world_set_time` (196) sets the realm's default clock from a writable global
  callback. The first committed change creates a local clock bank; global and sibling
  clocks are unchanged. A clockless realm refuses the operation. Each commit queues
  only the changed clock for players in that dimension. The separate tick-event proposal
  path is unchanged; this does not add custom clock registries or private player time.
- Stock `world_set_difficulty` (195) uses the same global write grant and transactional
  staging as PvP. The dimension stores its own difficulty, clamps changes to hard in
  hardcore, and sends effective difficulty and the existing lock flag to local players.
  Joining, realm transfer, player ticks and resident spawning use the destination's setting.
- Stock `world_set_pvp` (193) and `world_set_spawning` (194) stage per-dimension
  overrides in writable global event, command and task callbacks with `world_write`.
  Only committed changes reach the live border owner and its `world_border.dat` settings.
  Stock player melee/sweep and natural spawning use the local override, or the global
  rule when unset. Other damage sources and spawn causes are not covered by these hooks.
- Stock `player_open_book` (189) requires the virtual capability and an active player
  owned by the calling region. After commit, it displays a supported written book in
  the selected physical slot, opens the main-hand reader, and restores that slot
  without changing the inventory. Unhandled components are refused, not stripped.
- Stock `entity_set_velocity` (44) accepts a live player's entity handle in the owning
  region with `world_write`. Each component must be finite and at most 10 in magnitude.
  On commit the same player receives one motion packet and retains the server velocity
  with at least ten player ticks of impulse grace. Resident entities and mob AI orders
  are not implemented through this binding.
- Stock `player_heal` (164) requires `world_write` and a live player in the owning region.
  It cannot revive a dead player. The ordinary tick sends changed health after commit. The stock
  vitals owner resolves unmodified max-health bases from 1 through 20; larger or
  modified maximums are refused rather than silently clamped to 20.
- Stock `player_give_experience` (177) applies signed points on callback commit with
  `world_write` and a live region-owned player. Level, progress, total and score persist;
  nearby players hear eligible fifth-level sounds, and the player receives the final XP bar on tick.
  This does not expose newer XP read/set operations.
- Stock `player_set_food` (188) requires `world_write` on the player's region.
  A successful write is immediately visible to `player_food` (187) in the same
  callback but only changes stock vitals and sends health after the callback commits.
  A change to saturation alone is sent too; exhaustion and the food timer are retained.
- Stock `player_play_sound` (166) and `world_play_sound` (56) queue sounds on the master channel.
  Directed sounds require a live player in the same dimension; broadcasts require an owned emitter
  and use a strict distance of `16 × max(1, volume)` from actual player coordinates. Only a
  committed sound draws from the dimension’s gameplay RNG. They do not change the published ABI.
- `player_send_title` (185) sends timing, then optional subtitle, then optional title.
  Empty buffers omit text; an encoded empty string is sent. The stock bridge normalizes
  literal, keybind, translation, sibling and basic style fields. Structured values are
  bounded to 64 KiB, depth 16 and 512 nodes. Other rich components remain unsupported,
  not passed to the client unchecked. `player_clear_title` (186)
  preserves the reset flag. Both are region-owned and commit only on callback success.
- Stock `player_particles` (167) queues a protocol-779 particle packet for its one live,
  region-owned recipient and publishes only on callback success. Stock `world_particles`
  (57) requires the emitter point to belong to the calling region. On commit it sends
  the same packet to playing entities in that dimension whose block centers are
  strictly less than 32 blocks away. Both handle-only calls reject the 24 types with options;
  neither advertises the ABI 1.18 `particle_show` call.
- The shared stock host, including operator-approved Chicory Wasm guests, dispatches
  read-only chunk load (33) on first FULL and unload
  (34) before physical eviction. A load distinguishes a generator-finished body from a
  loaded full body. The event chunk handle expires after each listener invocation;
  its authorized NBT snapshot remains readable during unload, without a new ticket.
  This path does not replay native chunk-handle epochs or extend Wasm ABI negotiation.
- The read-only world metadata adapter lists only published world names. It respects
  world handle generations, reports pending/failed/ready for known open requests, and limits
  permission callbacks to the subject's world. Names use the original UTF-8 and retained
  result rules. It never opens or mutates a world. An ordinary region turn gets its names
  from the same bound directory; permission subject and generation-2 open states can be
  supplied as an explicit trusted snapshot. See [original-host comparison](../optional/chicory/fixtures/reference/WORLD-DIRECTORY.md).
- Read-only player identity uses distinct tick and network snapshots. A configuring peer
  can be named by its exact handle within the network callback but isn't enumerated or found
  as online. Existing cached profiles have read-only distinct handles and never override
  live sessions in lookups. Permission votes expose only their subject's UUID (not the
  player directory). `CalciteV1PlayerViewTest` checks the 88-byte ABI listing record,
  little-endian UUIDs, UTF-8 names and retained-result behavior. No profile network requests,
  authentication decisions, guest registration, or cache updates occur in this adapter.
  See [original-host comparison](../optional/chicory/fixtures/reference/PLAYER-VIEW.md).
- A trusted admission binding preserves the slot/generation from a connection to its
  configuring player. The reverse link is visible only to the current connection in PLAY;
  a departing player still has its own readable region state but no usable connection handle.
  Player location, mode and locale respect the region/world owner (with the upstream
  permission and NET locale exceptions). `CalciteV1AdmissionTest` uses synthetic accepted
  profiles and actual scheduler actors. See [original-host comparison](../optional/chicory/fixtures/reference/ADMISSION.md).
- A trusted synchronous join/quit bridge verifies the snapshot's actor and world before
  exposing the player handle and optional canonical message as unnamed NBT input. It carries
  the ABI event kind/target/priority and invalidates the invocation after the callback.
  Joins/quits are never cancellable. The default bridge remains read-only. Its explicit
  editable variant can stage or suppress only the optional message, requires a lent codec
  for replacements, denies observers, and drops edits from failed callbacks. It returns
  a detached decision, not a broadcast. The supplied plain codec covers strings and bare
  text objects; full registry-aware rich-text parity and production hooks are not claimed.
  See the original-host checks for [reading](../optional/chicory/fixtures/reference/JOIN-QUIT.md)
  and [editing](../optional/chicory/fixtures/reference/JOIN-QUIT-EDIT.md).
- The explicit ABI event registration transaction accepts validated load-only
  subscriptions, preserves priority masks and their little-endian handles, charges
  conflicts against the host effect budget, and drops failed loads. The host lends any
  live custom-event owners; this adapter does not define those events. Committed
  plans can be ordered by priority then authoritative plugin load position for
  join/quit, but do not install listeners or execute callbacks. The sequence fails
  closed instead of wrapping at its unsigned 32-bit boundary.
  See [original-host check](../optional/chicory/fixtures/reference/EVENT-REGISTRATION.md).
- A detached join/quit rehearsal can select routes from committed plans, optionally
  filter by a trusted owner, and consume only predeclared response data. Successful edits
  carry to later handlers; negative results, synthetic faults and skips don't publish
  edits, and later routes of a disabled plugin are ignored. It returns a message decision
  and bounded input history, not an actual plugin dispatch, timeout mechanism, or broadcast.
  See [original HostBox fixture](../optional/chicory/fixtures/reference/JOIN-QUIT-DISPATCH.md).
- Detached accepted-client movement rehearsal covers `player_move` and
  `player_move_block`. It reads the live actor-owned pre-move snapshot, emits
  the original unnamed-NBT fields, and stages cancellation while refusing all
  field writes. It distinguishes cancellation at either stage, discards failed
  writes, and fails closed after a scripted writable skip on the client budget.
  A `player_move` veto bypasses `player_move_block`; a look-only move cannot
  fire `player_move_block`. It never accepts or corrects motion, changes state,
  waits for actual guests, or installs server hooks.
  See [original HostBox fixture](../optional/chicory/fixtures/reference/MOVEMENT-EVENT.md).
- Detached `block_place` rehearsal uses an actor-owned player and a committed
  priority. Its unnamed-NBT envelope is rereadable during edits. Only the
  `state` proposal is mutable, represented by unsigned 32-bit `TAG_Int` bits.
  Observers cannot write, and a failed return drops both cancellation and edits.
  A proposal is not a placement and must not bypass the simulator's block,
  registry and inventory checks. No execution or server hook is added.
  See [original HostBox fixture](../optional/chicory/fixtures/reference/BLOCK-PLACE.md).
- Detached `block_break` rehearsal mirrors projected versus late cancellation,
  independent immutability for already-spawned XP and drops, signed XP
  proposals, and registryless unchanged-spill or empty-list responses. The
  bounded simple-stack snapshot carries original unnamed-NBT bytes. It never
  mines blocks, calculates loot, applies proposals, loads plugins or installs
  server hooks. See [original HostBox fixture](../optional/chicory/fixtures/reference/BLOCK-BREAK.md).
- Detached `inventory_click` rehearsal distinguishes the optional carried
  item from occupied menu slots. It borrows a per-invocation read-only
  inventory snapshot with a generation-stamped handle, supports size and
  bounded reads with retained-result retry, and denies all writes even with
  the inventory-write capability. The default core has no inventory
  access. The rehearsal can stage cancellation, but neither opens a menu
  nor simulates a click. See [original HostBox fixture](../optional/chicory/fixtures/reference/INVENTORY-CLICK.md).
- Detached `player_interact_block` and `item_consumed` rehearsals keep their
  distinct read-only envelopes: optional held item on a click versus the
  required consumed item with no hand or location. They accept bounded
  canonical snapshot bytes, stage cancellation, deny observer writes, and
  discard changes on a negative return. They do not simulate use, modify
  a held item, or replace the game's final held-stack check. See
  [original HostBox fixture](../optional/chicory/fixtures/reference/ITEM-USE.md).
- Detached `player_teleport` rehearsal lets a committed owner-bound call
  stage `to` and `to_world` using the original typed unnamed-NBT envelope.
  The ABI accepts wire-sized, correctly typed values even when they
  point outside the world or to a stale handle. A separate source-derived
  decision uses trusted player-liveness and active-world snapshots, checks
  coordinate bounds, and honors cancellation and failed-return rollback.
  Neither stage moves a player or sends a packet. See
  [original HostBox fixture](../optional/chicory/fixtures/reference/TELEPORT-EVENT.md).
- Detached `player_respawn` rehearsal is noncancellable. In contrast to
  teleport, respawn rejects stale worlds and out-of-bounds positions during
  field writes. The checks use the already published world vector, including
  dynamic handles, not pending open requests. An observer cannot edit;
  negative returns discard edits. Final selection can fall back to the vanilla
  destination if the world disappears. No respawn, storage or world change
  occurs. See [original HostBox fixture](../optional/chicory/fixtures/reference/PLAYER-RESPAWN.md).
- Detached global `tick_start` rehearsal uses the upstream signed game-time
  field, scopes the loan to its coordinator thread, and produces only ordered
  world-clock proposals through ABI 196. The default core does not provide
  them. Observation cannot rewrite the tick; a separate clock proposal
  still requires capability and a writable, clock-enabled world snapshot.
  Failed calls discard proposals. No time is changed, no packet is sent
  and no scheduler hook is registered. See
  [original HostBox fixture](../optional/chicory/fixtures/reference/TICK-CLOCK.md).
- Detached global plugin-session data rehearsal covers the capability-gated
  ABI 85–87 for one explicit namespace and bounded flat records. Reads see
  staged writes/removals and support retained-result retry. Successful calls
  return coalesced proposals; failed calls return none. No data is persisted
  by this adapter, and no saved data, other owners, or region forwarding is
  supplied. See [original HostBox and ServiceHost fixture](../optional/chicory/fixtures/reference/SESSION-DATA.md).
- The loader metadata preview reports what the pinned policy would decide
  for an already parsed manifest and trusted operator facts. It matches the
  original requested-only capability rules (including explicit deny winning
  for `session_op` even under trusted policy), diagnostic order, per-plugin
  budgets, major/protocol checks and no-pin raw-feature masking. It does not
  open an artifact, authorize a backend, install a grant or invoke a guest.
  See [original policy fixture](../optional/chicory/fixtures/reference/LOADER-POLICY.md).
- The resource metadata preview accepts bounded typed headers without I/O.
  It distinguishes source `main` syntax from portable bundle names, finds
  exact/case/file-folder conflicts, and reports declaration sizes and
  description/translation references against exact header names. It
  does not validate an archive, trust a source path, or load a resource.
  See [original metadata fixture](../optional/chicory/fixtures/reference/RESOURCE-METADATA.md).
- The Wasm directory import preview lists ordered imports directly from
  bounded caller-supplied bytes. It verifies section framing and UTF-8
  names using original import-kind decoding and limits. It is not module
  validation, grant selection or a loader; other section payloads are
  skipped and guest code is never run. See
  [original import reader fixture](../optional/chicory/fixtures/reference/WASM-IMPORTS.md).
- The Wasm export metadata preview compares already decoded descriptors to
  the original lifecycle signatures in their lookup order. Unload and
  exported memory are optional in this original contract. A separate check
  decodes supplied marker bits without calling an export. Neither check
  authorizes loading or changes the stricter Chicory fixture profile.
  See [original export table fixture](../optional/chicory/fixtures/reference/WASM-EXPORT-CONTRACT.md).
- The known Wasm import contract derives all 199 lowered signatures from
  the pinned logical catalog and matches the original generated table.
  It includes the scalar-width rule for synthetic slot bits, not memory
  access or dispatch. Known signatures are not capability grants or
  implementation coverage. See
  [original import table fixture](../optional/chicory/fixtures/reference/WASM-IMPORT-CONTRACT.md).
- The existing optional Chicory fixture profile takes signatures for its
  same eleven hard-allowlisted imports from the verified catalog and uses the
  detached ABI major predicate. Its new fixed-page test compares actual
  negotiation and an absent unload export with pinned Wasmtime. No loading
  path, instruction, import or capability was added to the profile.
  See [pinned negotiation fixture](../optional/chicory/fixtures/reference/WASM-ABI-NEGOTIATION.md).
- A detached built-in hook snapshot uses the original four-word activity
  index for committed subscriptions of enabled plugins. Disabled-only or
  custom subscriptions do not keep a built-in hook active. A miss skips
  detached route construction; the existing priority and load order are
  preserved on a hit. See [original hooks fixture](../optional/chicory/fixtures/reference/ACTIVE-BUILTIN-HOOKS.md).
- The detached global task queue mirrors the original scheduler's staged
  cancellation and replacement, due/order selection, and periodic timing.
  Unaccepted batches leave allocation gaps but publish no task changes.
  Taking a due task produces only a descriptor; no callback, ABI call
  route, owner following or actual tick is installed. See
  [original global task fixture](../optional/chicory/fixtures/reference/GLOBAL-TASKS.md).
- Detached global and player mail reproduces the original order of
  retained messages, global messages and each region's FIFO. It uses
  supplied online-owner facts and bounded offline retry. Results are
  delivery descriptions only, with no callback, send or live owner binding.
  See [original mail fixture](../optional/chicory/fixtures/reference/PLAYER-MAIL.md).
- A detached provisional player-task cancel preview keeps the original
  region authority check: a matching plugin in the issuing region may
  cancel, while a different region must also match the full player UUID
  and exact session handle. A failed call publishes no cancellation
  proposals and no task is actually canceled. See
  [original provisional task fixture](../optional/chicory/fixtures/reference/PENDING-PLAYER-TASKS.md).
- Detached readiness for committed player tasks keeps a one-shot due
  during Configuration and advances repeats from the observed tick.
  It rechecks the supplied phase facts between ready and take and
  returns only descriptions, not callbacks. See
  [original Configuration/Play task fixture](../optional/chicory/fixtures/reference/PLAYER-TASK-PLAY.md).
- Detached scheduler lifetime facts distinguish a same-session transfer
  from reconnecting with a new session handle. A late quit for the old
  handle does not end the replacement owner. Ended owners and stopped
  plugins filter only supplied task descriptions, including provisional
  ones. See [original task invalidation fixture](../optional/chicory/fixtures/reference/TASK-INVALIDATION.md).
- One package-local task rehearsal exercises ABI 90 in an explicit
  trusted regional loan, then a detached barrier, Configuration/Play,
  owner transfer and replacement-session cleanup. A trusted synthetic
  callback reads captured bytes through ABI 6. The ordinary Core and
  Wasm profile do not enable this scheduling path. See
  [original owned-task fixture](../optional/chicory/fixtures/reference/OWNED-TASK-REHEARSAL.md).
- `calcite.plugin.PluginHostTest` builds and loads real fixture JARs with a full
  JDK. `LegacyBundleTest` exercises metadata validation and path rejection
  without extraction. `CalciteV1CoreTest` checks wire golden vectors and
  context expiry. All run via `./build.sh test`.

Regenerate ABI metadata from the pinned upstream checkout:

```sh
python3 tools/gen-calcite-java-plugin-abi.py upstream/plugins/api/v1/calcite_v1.toml \
  src/main/java/calcite/plugin/CalciteV1Catalog.java
```

Use `--check --reference baseline` to verify both the input schema and the
generated catalog without writing. For example, from the repository root:

```sh
git show 2246d8100a78d9ab7784a3907e5d95fb0e051c80:plugins/api/v1/calcite_v1.toml |
  python3 java/tools/gen-calcite-java-plugin-abi.py --check --reference baseline - \
    java/src/main/java/calcite/plugin/CalciteV1Catalog.java
```

To measure drift against the separately pinned synced source, use
`faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1` and `--reference faf2c24c` instead.
That check currently reports a stale catalog: the synced schema adds six
functions and the `moderation` capability. Passing the synced schema as
`baseline` reports a wrong input schema instead. The runtime catalog still
uses the baseline. Re-check compatibility and the Java generator before
changing it; a catalog entry alone does not implement an ABI call.

## Gaps

No C dynamic linking/bind table, full `calcite_v1` linear-memory dispatch, general
Wasm execution, native/Wasm fuel, live chunk directory/region bindings to the ABI, legacy `.calcite` loading, NBT-compatible
saved records, transactional world/player edits, cross-region plugin messages,
mod handshake, provider hooks, hot reload, plugin registry, directory/signing,
or full server event wiring. No legacy binary or vanilla compatibility is
claimed for the Java SPI.

### Stock Overworld density loan

The standalone `calcite_v1` dispatcher can read three stock Overworld
density entries (continents, erosion and ridges) in an explicit owner-supplied
worldgen loan. The owner supplies the registry indices and the dimension seed.
The call reads the raw float point of the existing seeded graph and widens it
to the ABI's little-endian f64. It does not run or modify the stage's RNG.
No loan is installed by the server. Other registered functions return
unsupported; absent generation, missing sampler, bad handles and bad output
ranges leave the destination unchanged.

The 45 point values in `worldgen-density-1197.tsv` were produced by the
native `DensitySource.at` from `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`
with the pinned Calx compiler and official 26.4.1 bundle. To reproduce,
copy `tools/reference/worldgen_density_1197.calx` to `src/` of a disposable
checkout of that revision, then run:

```sh
calx build --release src/worldgen_density_1197.calx -o /tmp/worldgen-density-1197
/tmp/worldgen-density-1197 /path/to/server-26.4.1.jar
```

This is a detached ABI slice, not native/Wasm loading, a live generation
callback, custom data-pack evaluation or general named density support.

The separately generated `CalciteV1SyncedCatalog` records the `faf2c24c`
schema, including the moderation capability and functions 199 through 204.
Generate it with `--catalog synced` and the pinned schema. The active runtime
still uses `CalciteV1Catalog` and its baseline ABI. The additional metadata
does not enable those calls.

`inventory_set` (#70) stages saved stock stacks or clears for a live player's 41 slots.
Within the callback `inventory_get` sees these writes. Success flushes the normal inventory
menu once; a failed callback or stale owner cannot change it. While a stock table, storage
or station is open, visible player slots sync through that menu, followed by direct updates
for touched armor and offhand slots. This does not grant access to the container's contents.
