# native stock original-mob retries and own-seed generation (CAL-3259)

The existing normal noise generated-FULL stock farm owner now ports the
actual nested attempt loop of `world/natural.calx::spawn_for_generation`.
Previously any failed member discarded the entire candidate pack. A
proved placement rejection spends the native four-attempt wander,
whereas proved collision or spawn-floor-tag failure takes the native
`continue` without yaw or wandering draws. Earlier successful members
are retained. The admitted five stock species and their precise regional
constructor reservations are unchanged; no constructor is fabricated for
a rejected attempt.

Only known static full floors, cell-contained solid obstacles, transparent
empty-shape stock flora and open sky are proved. The collision query receives
the existing immutable generated 3x3 columns, testing its native swept
collar so a missing neighbor or unsupported shape cannot be passed as air.
Unknown fluids, conditional collision, unproved light and unavailable
positive species still decline the whole pack; there is no speculative
reservation for a failure that could occur after the native maker.
The verified stock animal/mooshroom floor tags contain grass/mycelium only.

The initial decoration float is tested before constructing the expensive
named positional region random: there are no regional draws on the native
negative branch. The open-sky proof scans only the occupied final surface
column, not hundreds of already-known air cells above its world-surface
height. No numerical approximation, altered decoration seed or changed
eligible biome chance is used.

`tools/reference/reproduce-stock-generation-farm-retries.sh` extracts
the exact native selection/attempt/wander control loop, legacy decoration
and xoroshiro positional RNG and sheep color source from Calx
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, substituting the exact
controlled fixture outcomes for geometry and the conventional sheep
finalizer. The ten scalar rows have SHA-256
`7bcec783b3d6a89867c6d20cf2718e7510c0c963ef390a86e87901a889aa68fc`.

`calcite.runtime.StockGenerationFarmTest retries` runs glass placement
rejection, stone spawn-tag rejection, an adjacent solid collision and
transparent short grass (seeds 5/12). Ten native exact rows are reserved
by the actual generated body owner, published as physical FULL/Anvil
sidecars under their own generator seed, and cold readmitted without
duplicate constructor rows. A missing collision halo is refused.
`StockGenerationFarmTest noise` independently runs an actual stock
normal noise and decoration cohort for seed12 chunk (2,2) (319 steps),
validates four sheep at actual heights 71/72/72/72 with native
x/z/yaw/traits, and publishes/reopens those physical FULL entities.
Two tested seed5 forest noise cohorts refused the remaining unproved
geometry/species, not treated as successful generation.

This is the already admitted ordinary stock generation owner, not the
private managed positive-farm gate or the missing dynamic plugin CREATE,
slime-spawn or trial-spawner runtime. Those remain separate.

## post-light original mob rule

On the ordinary, enabled fresh-generation path, the center's already settled
light now feeds Calx's Animal/Mushroom raw-brightness threshold. Sky >8
succeeds without reading block light; otherwise block light must exceed 8.
A dark attempt repeats at the same location without consuming yaw, constructor
or wander randomness. No extra terrain read, light propagation or ticket is
needed. Detached shaded layouts still supply no proof. This does not admit
positive managed generation, a new species, an unknown shape or a saved FULL.

Run the fixture with `calcite.runtime.StockGenerationFarmTest light` and
reproduce its native rows with
`reproduce-stock-generation-farm-retries.sh <calx-checkout> <compiler> light`.
Five physical 3×3 grass/leaves/lamp neighborhoods pin both light levels at all
256 candidate cells and publish/reopen their FULL and entity sidecars. They
cover sky 9/8, block 8/9, and a single point lamp where only the first sheep
succeeds. The nine successful placement/yaw/trait rows come from the original
pinned Calx choice/attempt loop and raw-brightness predicate using the
controlled light fields, not a claim that a second full native server ran.

## real stock surfaces

The normal Overworld generation worker also uses the stock native
`top_non_colliding` LAND adjustment. The 37,840-state bitset is regenerated
by `java/tools/extract-stock-land-paths.py` from the pinned Calx revision,
with the same stock state IDs. In that revision LAND is entirely static:
no conditional fluid-dependent values. Water lowers the candidate to its
surface block, whereas lava does not. Both fail the existing ground
placement predicate and spend the native wandering draw. Dirt path and
farmland have their ordinary stock placement flags; thin snow and other
supported static partial shapes use the actual pinned native collision boxes
(verified equal to movement geometry, with epsilon for non-full boxes).

Pure water/lava in the collision collar do not become artificial solid
blocks. A liquid overlapping the inclusive species obstruction volume still
withdraws the entire plan: the native *after-construction* failure path
would own constructor IDs/randomness not represented by this bounded plan.
Dynamic or projecting shapes, wet/waterlogged shape lanes and positive
managed generation are not enabled.

`calcite.runtime.StockGenerationFarmTest surface` compares 21 exact native
positions/yaw/traits for six physical neighborhoods, including both fluid
heights, ordinary dirt-path placement, snow layer 1 versus 2, and a dry
animal body beside water. Every successful plan is published to ordinary
stock FULL storage and reopened cold, and the intersecting-water control
remains refused. Reproduce the native fixture with
`reproduce-stock-generation-farm-retries.sh <calx-checkout> <compiler> surface`.
The native fixture compiles the actual stock `state_path_facts`,
`top_non_colliding`, `overlap_by`, and selection/retry loop against
controlled fields; it does not run a second full native server.
