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
