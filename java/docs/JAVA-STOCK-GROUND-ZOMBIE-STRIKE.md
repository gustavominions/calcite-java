# ordinary grounded zombie reach strike

Pinned Calx `0a957126`, #1785. The preceding ground-melee chase
excluded close players using an inflated resident search shell. Native
`Entities.push_entities_from` first finds nearby rows but requires the
player's actual pushable box to intersect the mob's occupied body.
The owner now retains the full existing held/opaque resident shell
check, allows the sole selected player inside that padding *only*
when its authoritative current ordinary standing hitbox and level
presence agree across the existing player rosters, and the actual
mob sweep is disjoint from that box. No other peer, scaled/nonstandard
body, uncertain geometry, overlapping entity or new holder is
admitted. The existing path, fluids, actual neutral movement and
geometry-version fences are unchanged.

The native `melee_goal` can now issue its actual stock reach-and-sight
offer, set the 20-tick cooldown, and retain the real path, even in
range while the player is physically disjoint. The regular attack
queue uses the **pre-move** position, actual resident and permitted
player identities and existing unarmed damage attribute. The existing
`LiveMobDamage` consumes that offer; no damage authority or mitigation
implementation has been replaced. The known unarmed swing is main
hand/default attack/6 ticks, published to the current ordinary
resident tracker by its transient sequence before the tracker's
movement packet; late pairing does not replay old swings. The sequence
is never saved. Overlap or lost geometry withdraws the source-owner
receipt and its retained cooldown still fences immediate duplicate
fallback offers.

## native and physical gates

Native compiler `d41d6e119a66983359184bdde464281da7c4debb`,
release x86-64-v3. `world/mob.calx` source SHA
`0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef`.
The reference `java/tools/reference/stock_ground_zombie_strike_fixture.calx`
uses actual native `Mob.loaded`, `Entities.tick_next`, native melee
and swing receipts, and the real current player's pushable box. Eight
native trajectories cover both entity-ID selector parities, initial
axis and diagonal reach, and a continuously selected player's later
approach/retarget. They include attacks separated by the native
cooldown (turns 16/37 and 1/21/41). The source rows keep only the
contiguous active, disjoint-body prefix; the first stopped/overlap
turn needs a different owner. All **178 native frames / 12 strike and
swing receipts** are matched by both Java constructor routes:
**356 physical FULL/Anvil frames, 24 actual native strike offers,
24 actual ordinary player hurt-owner settlements and 24 tracked
native swing packets**. Position, delta, rotation, navigator nodes and
clocks, aggression, attack cooldown, pre-move source bits, RNG and
sounds are compared; the player snapshots follow the native input
observations, not an invented knockback trajectory.

The actual ordinary no-gear player hurt owner reduces health by its
stock Normal-difficulty amount, emits the source-bearing
`mob_attack` damage and health packets, and consumes every offer once
even if called twice. Sixteen victim saves written/read by the
ordinary physical `PlayerSaveFiles` preserve resulting health and
motion; sixteen resident Anvil roots cold reopen separately. Sixteen
real overlapping-player controls retire the exact private owner
without bypassing the remaining attack cooldown or emitting another
swing, offer, or accepted damage receipt. Ticket demand is unchanged.

The fixture invokes native goal/world entity ticks, not the complete
native server connection hurt pipeline; the latter is not claimed by
the Java actual existing hurt-owner settlement check. Damage effects
outside ordinary stock unmodified attack, actual pushes/cramming,
equipment-derived effects, positive competing goals, mobGriefing=true,
general authenticated client scheduling and full #1785 remain outside.

Reproduce source rows: copy the fixture into the pinned native
`src/test/` under its name, build release x86-64-v3, run for each mode
0..3 and each entity ID 1..2 in that order with arguments
`mode id base 45` (base 13 for ID 1, 14 for ID 2), and retain each
contiguous prefix while column 9 is true (goal running) and the last
column is false (no body overlap). Reference TSV SHA-256
`f1adec7dd9a18a5d8540a472531003ddcf302bc791fb9bb52e6147d53ef1fe5a`.

The later [ordinary target-selection owner](JAVA-STOCK-GROUND-ZOMBIE-SELECTION.md)
extends the previously sole-selected-player lane to distinct nearest
current ordinary players and the default rule after a proved negative
egg search. It retains the existing attack and body-overlap authorities.
