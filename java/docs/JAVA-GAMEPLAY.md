# Java gameplay workstream

Upstream revision: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`; data version: Minecraft 26.4.1 as pinned by that revision.

| Java class | Upstream area | Evidence |
| :- | :- | :- |
| `Aabb`, `PlayerPose`, `BlockPos` | `world/collision.calx`, `world/pos.calx` | Position packing, negative chunks, clipping and pose tests |
| `BlockRaycast` | `world/clip.calx` | Ported upstream slab, face, interior, approximate-direction and border cases; own DDA/fluid-mode tests |
| `ShapeCollision`, `MovementShapeCatalog` | `world/movement.calx`, `world/movement_shapes.calx`, `world/collision_shapes.calx` | 841 exact binary64 comparisons from the stored upstream movement-shape oracle; 336 shapes and 37,840 state-to-shape mappings |
| `PlayerInventory`, `EnderChest` | `world/inventory.calx` | Menu/command slots, watch epoch, bundle-selection lifecycle, and saved-slot tests |
| `ItemCooldowns`, `LevelQueue`, `LocalDifficulty` | `world/cooldowns.calx`, `world/level_queue.calx`, `world/difficulty.calx` | Unit coverage for order and expiry, breadth-first callback generations and the limit, and difficulty across age and moon phases |
| `ScheduledBlockTicks` | `world/ticks.calx` | Scheduler probes: see runtime tests and oracle coverage |
| `FluidCurrents`, `RedstoneOrientation` | `world/currents.calx`, `world/orientation.calx` | Ported upstream scaled-player eyes and dry-section checks, current vector/impulse tests, and 48 orientation index round trips |
| `AuthoritativeMovement`, `MovementCollisionWorld`, `PlayMotionBinding` | `server/network.calx`, `world/living.calx`, `world/body.calx` | Movement/tick/load/teleport acknowledgement and relative correction order, upstream fast-flight scenario, shape-backed collision checks, crouch edge, plugin cancellation and floating checks; binary movement-to-correction loop across the Java wire codecs. No live session or level wiring. |
| `BodyKinematics` | `world/body.calx` | Upstream fall, landing and border walk checks, plus tests for stepping, gravity, honey, bubble columns, and piston caps |
| `ExperienceOrb` | `world/experience_orb.calx` | 11 exact position/motion/ground checkpoint rows for falling and following; seeded fields and lava, merging, expiry, and logical saves |
| `PlayerDigging`, `PlayDiggingBinding`, `PlayBlockActionPackets` | `server/network.calx`, `world/digging.calx`, `protocol/play.calx` | Start/face/stop/abort, one-tick vs delayed break, protected blocks, same-target cancellation, progress animation, prediction ACK and retained block-entity order; 21 official native wire vectors. Level mutation, rewards, wear, and plugin transactions are delegated to a live-level adapter. |
| `Mining` | `world/digging.calx`, `world/block_facts.calx` | Built-in block hardness/tool rules and ported digging speed/progress and scaled reach checks |
| `MobPathSearch`, `WalkNodeEvaluator`, `VanillaPathTerrain` | `world/path_finder.calx`, `world/paths.calx`, `world/entity_facts.calx` | 37,840 built-in path types, direct-mapped block path cache, 14 upstream hazard cases, floors/doors/rails, and upstream straight/step/drop path, debug, target-order and thin-fence probes. The wired level, data-pack classification and flying/swimming evaluators are not ported. |
| `MobEffects`, `PotionContents`, `ConsumeEffects`, `PlayerEffects` | `world/effects.calx`, `world/consume_effects.calx`, `world/player_effects.calx` | 41 effects in registry order, 3,157 tick decisions, 48 stock potion definitions and colors, exact saved NBT and detached player lifecycle tests |
| `PlayerStatus` | `world/player_status.calx`, status sync in `server/network.calx` | 19 native float-bit food and regeneration traces, 3 typed NBT projections and 6 exact Play health/XP packets |
| `CombatRules` | `world/living.calx` | Upstream cases for armor, resistance, protection, hit cooldown and in-game knockback vectors |
| `FlowingFluid` | `world/flowing.calx` | In-memory tests for downward and sideways water, slopes, source conversion, lava contact, delayed rescheduling, plugin veto, and waterlogged fire extinguishing |

Regenerate the gameplay data and expected values without downloading proprietary game files:

```sh
python3 tools/gameplay-fixtures.py /path/to/upstream/calcite .
```

`FlowingFluid.World` is the implementation boundary for block facts, read/write, scheduler, sounds, and game events. These tests use an in-memory adapter; there is no live level adapter in this workstream. Its custom routing slope is bounded at 12; upstream routing accepts generic numeric overrides. Experience orb, inventory, and cooldown snapshots are domain values, not claims of NBT or hot-restart byte parity. Stored movement fixtures cover per-shape clipping, not complete entity movement, networking, or whole-world determinism. Full entities, AI, combat orchestration, redstone propagation, the item-component registry, menus, and vanilla command parity are outside these implemented slices.

The block-action packet vectors are in `src/test/resources/calcite/game/digging-native-26.4.1.tsv`. To regenerate, compile `tools/DiggingPacketVectors.java` against the pinned official Minecraft 26.4.1 server and its libraries, using the upstream vanilla adapter's `calcite.rig.vanilla.RegistriesProbe` and a Java 25 runtime. Run `calcite.rig.vanilla.DiggingPacketVectors <output.tsv>` on that same classpath. The default Java 21 tests only consume the small text fixture; neither proprietary classes nor external network access are needed to run them.

## Item cooldown lifecycle

`ItemCooldownReferenceTest` replays 48 operations from the pinned original
`world/cooldowns.calx`: map growth before simultaneous expiry, replacement
and removal, a zero-duration fraction, and float rounding after tick
16,777,216. At four checkpoints it decodes the original state in the test
and checks the Java snapshot and continued sequence. This does not add a
production hot-restart codec or live cooldown dispatch.

To regenerate `src/test/resources/calcite/game/item-cooldown-native-26.4.1.tsv`,
copy `tools/reference/item_cooldown_fixture.calx` into `src/rig/` of the pinned
original checkout and run `calx run src/rig/item_cooldown_fixture.calx` with
the pinned Calx compiler. It does not need game assets.

## Effects and potions

`MobEffectsTest` checks `src/test/resources/calcite/game/effects-native-26.4.1.tsv`
against the Java implementation. The data was generated from the pinned
original revision using `tools/reference/mob_effect_fixture.calx`. Copy
that fixture into `src/rig/` of the original checkout and run
`calx run src/rig/mob_effect_fixture.calx` to regenerate it. The Java
test runs offline without the Minecraft JAR. It compares registry IDs,
metadata and modifier bits, tick rules over seven amplifiers, stock potion
effects and opaque colors, and exact binary NBT for three saved instances.

The player state queues additions, refreshes, removals, criterion snapshots,
sounds, raid and freeze events in original order. It leaves damage and
event delivery to its owner and receives real attributes and player status
through an adapter. Its test adapter covers expiry, healing and ordered
refreshes, but the model is not yet wired to a live player owner. Item
consumable and death-protection actions are decoded; executing them against
a level, totem handling, and the full living-entity effect tick are separate
work. This slice does not change the sealed replay percentages.


## Player vitals and food

`PlayerStatus` preserves the original save-field defaults and numeric
coercion, including deferred absorption clamping. It tracks peaceful
regeneration, the two food-based healing rates and the starvation timer;
the owner's combat path still handles a requested point of starvation
damage. The existing health and experience codecs receive the original
health, saturation-zero and total-XP update decisions.

`PlayerStatusTest` consumes `src/test/resources/calcite/game/player-status-native-26.4.1.tsv`.
To regenerate it, copy `tools/reference/player_status_fixture.calx` into
`src/rig/` of the pinned original checkout and run it with `calx run`.
The Java tests compare exact float bits and packet bodies, and compare
NBT field values and types without requiring compound key order.
The explicit saved-world pose route can opt into these vitals with
`realmAnchorWithPlayerStatus` and `Session.withPlayerStatus`. Only a
stationary, ordinary survival player in a peaceful flat Overworld, over
a clear stone floor, with no active effects, equipment or special owner
routes can use it. It sends health/XP through the existing Play
transcript, advances food and healing on the admitted owner tick even before the
motion acknowledgements, and
saves the authoritative status with the pose on a clean drain and flush.
Unsupported admission is rejected before the lease goes live; an
out-of-scope pose must not be saved as a successful continuation. The
default listener and ordinary saved-pose route remain unchanged.

`SavedPlayerStatusContinuityTest` exercises real Anvil admission, the
Play read/own/write lanes, admitted tick timing before and after motion acknowledgements, health/XP packets,
two separate save/reopen cycles and the saved natural regeneration
gamerule. Its channel is an in-memory fixture, not a separate TCP/login
check. Active effects, damage, exhaustion caused by movement, non-idle
gameplay and player metadata replication to other clients are outside
this scope.

## Experience progression

`PlayerStatus` applies the original level costs, point and level grants,
score and total arithmetic, fractional overflow into adjacent levels,
and explicit experience update invalidation. It retains the XP seed
and saved fields. Orb pickup, Mending and the level-up sound are
owner behavior; the model does not create an award by observing an orb.

`PlayerExperienceTest` compares bit-exact results with
`src/test/resources/calcite/game/player-experience-native-26.4.1.tsv`.
Run `tools/reference/build-player-experience-fixture.py` with the
original `src/server/network.calx` as its argument, save stdout to
`src/rig/player_experience_fixture.calx` in that original checkout,
then run it with Calx. The generator extracts the original progression
methods and replaces only the score field access and world sound
delivery with a synthetic in-memory fixture.

## Connecting ordinary held items to effects

Item serialization is not item use. The Java Play owner currently
recognizes `use_item_on` for bounded block interaction and has an
opt-in stationary peaceful vitals model; it does not run ordinary
`use_item` or an active item-use lifecycle. Connecting an ordinary food
or drink requires the following original boundaries:

- Bind `use_item`, release/cancel and the chosen hand to authoritative
  inventory on the admitted owner. Re-read held state, game mode and
  cooldown in `use_held`; track the native stack, hand and remaining
  ticks through `start_using`, `player_using` and `complete_using`.
  Cancelling or changing held state must not consume the old stack.
- Resolve the effective stock `consumable`, `food`, `potion_contents`,
  duration scale, remainder and cooldown components before enabling a
  supported item family. Keep `consume_held` listener order and effect
  RNG, perform instant effects at consumption, add timed effects to the
  same actor, then shrink/remainder/cooldown and sync inventory exactly
  once. Throwing a splash or lingering potion is a different path.
- Bind `PlayerEffects.State` to the actual vitals, active attributes,
  and supported combat/health owner rather than faking them. The original
  `player_tick_effects` runs before natural regeneration and food;
  `tell_effects` sends ordered owner updates, while tracked entity
  metadata is handled by the tracker. Save/reload must preserve the
  effect state through the same owner and storage drain.

The prepared regeneration owner turn compares exact effect packet
bodies with a native fixture. To regenerate
`src/test/resources/calcite/wire/prepared-regen-notices-calcite.txt`,
copy `tools/reference/prepared_regen_events_fixture.calx` into `src/rig/`
of the pinned original checkout and run
`calx run src/rig/prepared_regen_events_fixture.calx`. It uses native
`PlayerEffects.act/end`, `tick_food` and the Play packet encoder, with
the projection from `effect_packet` and `tell_effects`. It checks the
change notices before food/health/XP, including expiry and a hidden
promotion that also triggers the periodic refresh. It leaves metadata
for the tracker.

`PreparedRegenerationContinuityTest` also joins through an explicit
local-only prepared route. It preflights the current saved player and
uses one state for join effect bodies, ticks and saving. It checks
refresh and expiration while teleport and PlayerLoaded are pending,
preserves post effect names, and reopens the saved duration after a
clean drain. It exercises enabled and skipped tracker turns before
connection ticks, and refuses non-peaceful admission, unsupported
effects and a failed join without changing the player file. The
fixture supplies tracker eligibility and observes the criterion;
it does not port the advancement owner or enable effects on the
default listener.

A bounded first integration can verify an ordinary consumed potion's
count, remainder, effect update, countdown and saved reconnect, plus a
cancelled use with no change. Unsupported effects, damage and other
routes remain out of scope until their own owners are ported.

## Prepared ordinary experience orb

The explicit `reserveOrdinaryOrbPlayer` / `realmAnchorWithOrdinaryOrb`
route owns one canonical airborne orb in the already decoded flat
Overworld. Every other sidecar slot in the prepared FULL neighborhood
must be absent or canonically empty. The owner checks real saved terrain,
the border and a swept air box away from its one stationary player.
The existing saved distance graph supplies holder and simulation
readiness. A new ready resident installs after its first level pass;
frozen or unready passes cannot age it. No default admission or broader
entity loading, pickup, collisions or attraction is enabled.

The prepared owner may also bind its one Play tracker to the exact
same anchor and distance membership. It samples the authoritative saved
entity once per eligible level turn and pairs only after the viewer's
stored chunk batch. Expiration removes a paired orb once. This tracked
admission does not transfer realms or replace the listener. The test
compares the five Play bodies against the original tracker/encoder:
copy `tools/reference/prepared_orb_pair_fixture.calx` into `src/rig/` of
the pinned checkout and run `calx run src/rig/prepared_orb_pair_fixture.calx`
to regenerate `src/test/resources/wire/prepared-orb-pair-779.hex`.

The normal clean drain freezes the orb alongside the pose. The storage
lane revalidates the exact neighborhood before writing and only updates
the existing orb slot. Expiration clears the slot, rather than writing
an empty entity list. The regression checks actual Anvil read/write and
byte-for-byte native NBT from pinned upstream `faf2c24c2`, including
fall distance computed from the rounded position change.

To regenerate `src/test/resources/calcite/game/prepared-orb-anvil-calcite.txt`,
run `python3 tools/reference/build-prepared-orb-anvil-fixture.py <upstream-checkout>`
from the Java directory and save its output as
`src/rig/prepared_orb_anvil_fixture.calx` in the pinned upstream checkout.
Then run `calx run src/rig/prepared_orb_anvil_fixture.calx` there. The probe
uses the original orb loader, tick, saved entity codec and Anvil NBT
framing, not a Java-generated expected value.
