# Natural-spawn population until physical death retirement (#1806)

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1806/CAL-3203. `src/world/entities.calx::counted` and the
cached `counted_mob` condition include a body that neither needs
persistence nor has been removed, in an accessible section. They
do **not** require `living.alive()`. For its full loaded chunk,
`src/server/network.calx::spawn_state_of` counts the body through
`natural.calx::SpawnState.count_batched`, including the cost
observation and global/local cap charges. An ordinary corpse is
still a mob row during the 20-tick death animation, before
physical retirement. Selectors and hit targets use a different
Alive criterion.

The Java actual admitted resident owner incorrectly filtered out
zero-health bodies in both `population` and `spawnDensity`.
These now retain nonpersistent residents until the existing
owner removes their row. Persistence, cap arithmetic, category
list, caller RNG, admissions, terrain read APIs and removal
lifecycle are unchanged. This does not add hidden/UNKNOWN
native visibility ownership, opaque/custom species, complete
native spawn-cost read status, or the complete shared level RNG
and spawn scheduler. The witnessed residents are already admitted
on held FULL terrain.

`NaturalCorpsePopulationTest` runs actual `tickOwnedNatural`
and `tickAfterNatural` owner calls using pinned stock server data,
a held neutral stock terrain column, and physical Anvil entity
rows. It records the existing cost-biome reads in resident order
and actual origin attempts, with a closed-origin sink to isolate
the gate from the independent legacy RNG:
- creature cap 10 and monster cap 70, each on global and local
  cap cuts, blocked while a nonpersistent body remains; one
  origin read after removal releases its slot;
- nonpersistent live cow, real lethal strike, and every one of
  its subsequent dying turns; target Alive is false immediately,
  but the count and its position's biome observation persist
  through physical Health=0/DeathTime=19, then end at retirement;
- saved dying cow and zombie, persistent live and dead controls,
  exact read order, physical removal and unload/reopen.

The old owner loses the first corpse's biome observation on the
same fixture. The candidate passes the four cuts and 20-turn
death trace with no new admission. The existing 64 closed-origin
and 96 mixed-category tapes (1,359 admissions), 16 global/local
cap witnesses, 320 ordered-candidate tapes, stock natural receipt,
item/pig selector, attack-memory and death-lifecycle suites pass.
NaturalFarSpawnTest passes all 256 near/far pairs (502 equal rows),
32 monster continuation tapes, and 12 additional physical
grass/full-column admissions when assertions are enabled.
The fixture's readiness install uses Java assertions with
side effects; the earlier run omitted `-ea`, not a source
regression. All subsequent fixtures use `-ea`.
