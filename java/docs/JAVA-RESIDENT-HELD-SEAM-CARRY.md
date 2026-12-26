# Dry ordinary resident carry across already held columns

Native reference: Calx `0a957126`, CAL-3225/#1816 and
CAL-3242/#1829. `src/test/quick_ticks.calx:inside_in_order` checks
the four-column corner movement path against ordinary per-block
inside observation with varying remembered columns. The previous
Java dry adult carry proof deliberately stopped before a chunk's
edge margin even if every swept column was already FULL and admitted.

Extend the real movement owner's dry carry admission to a shared
swept AABB enlarged by (2.001,3.001,2.001). Every intersected
column must already be terrain FULL and have an admitted entity
owner without opaque saved rows (the unimplemented native hard
colliders can otherwise be hidden in those rows). The check itself
does not load, ticket or admit anything. The bound on finite
requested components, stock catalog, actual whole-row/cell
geometry proofs, dimension/world border and collider checks
remain. The terrain proof uses the actual held row/slot access
across signed seams and four-column corners; both source and
destination share the existing resident owner. The old isolation,
input/lifecycle/equipment, stuck, material and honey-fall guards
remain. Vertical and stationary NoAI contacts also use the same
owner-shell proof.

The resulting stock-air and homogeneous floor trajectories may
cross between already admitted owners, preserving the snapped
move, exact carry/friction/gravity ordering, inside/fall settlement,
and normal dirty source/destination Anvil handoff. Neither an
available destination alone nor a clear endpoint suffices; a
missing neighbor, a terrain-only neighbor whose entities have not
been admitted, an opaque neighbor, or a solid in the proof shell
still leaves the previous movement path. This is specifically the
no-new-load FULL subset. Native dynamic ticket asks/order,
UNKNOWN or remembered-none promotion, the quick slime lane,
unheld destination movement, peers/pushing and general AI remain
outside the receipt.

`ResidentHeldSeamCarryTest` drives six actual live routes
(eight movement turns), including east/west, positive and
negative diagonal corners, a northward neutral-floor landing,
stationary vertical movement near a held seam and two physical
cold reopens. Each route compares raw position, motion, ground,
fall and exactly one physical entity Anvil row in the resolved
owner, with the old source row cleared after transfer. Across
every route the observed terrain-storage read count and loaded
entity-owner set remain unchanged during motion. Five controls
(missing, terrain-only, opaque boat, solid shell and incomplete
corner) retain the former fallback without admitting or loading
neighbors. The old path fails the first crossing: X=15.9 rather
than 16.1. This is a bounded source-formula/physical Java
receipt, not a fresh native binary comparison, dynamic read
order or a full playability/performance claim.
