# native default redstone wire power propagation

The pinned Calx source `world/block_updates.calx::wire_power_with_notice`
updates only the wire's power with flags 2. Its seven centers (the wire
and its six neighbors) notify in the native BlockPos HashSet bucket order,
retaining the original wire as the origin except at the first center
itself. This is the real shared Java stock power evaluator, not a second
managed-only simulation. It replaces the old one-ring flags-3 write which
left stale powers on vertically adjacent dust.

The signal calculation keeps the native direct-power 15 early exit and
otherwise traverses horizontal neighbors: upward where the beside block
conducts and the upper current cell doesn't, downward otherwise, with
one-step attenuation. The managed preflight already owns the two-cell
closure, canonical wire shapes and physical loaded FULL/timer footprint.
The old vertical torch feedback refusal is replaced by a flags-2 receipt
for every actual power mutation. No experimental evaluator, custom power
callbacks, new placement/removal behavior, guest authority or dynamic
support claim is added.

`tools/reference/reproduce-stock-wire-notices.sh` extracts the exact
native notification loop, bucket hash and BlockPos packing from revision
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`. It produces 525 order cases
(3,675 centers), SHA-256
`46f2de35e3923d1aca009d41cf53d1eb63d84fef04aa9d33b5e1c98bc0a3637c`,
which `calcite.runtime.StockWireNoticesTest` obtains through the
actual shared visitor. Its cases straddle signed and wrapped hashes.
The physical `calcite.world.ManagedButtonRuntimeTest vertical` now runs
the previously refused stepped circuit: floor and wall torch feedback
burn out at turn 57, both saved retries survive a compound cut and
relight at 217. An independent low-to-high observer pulse generates
wire strengths 15 and 14, then 0 and 0, and the upper copper bulb switches
with exact physical light and a cold owner reopen between edges.
