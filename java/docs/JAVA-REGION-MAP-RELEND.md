# Region map counter at both barriers

The optional map counter in `RegionActors` follows the pinned
`Regions.world_phase` and `Common.rehand` timing. Before the world workers
start, the coordinator checks whether the actor holding the counter alone
has changed, including when the global phase gave its own actor local
work. If it changed, the previous map answers remain readable for that
world phase. The end-of-tick barrier allocates newly requested IDs and
clears the previous answers even when the ownership snapshot is unchanged.
Requests follow actor ID, then local request order.

`RegionRelendTest` drives that opt-in path with one and four Java workers.
The original `Regions` and `Counter` run the same fixed layout at one and
four workers in `tools/reference/region_relend_fixture.calx`, pinned to
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The 24-line trace matches byte
for byte. Answer `555:0` survives the mid-tick handoff. The barrier replaces
it with `700:1` and `701:2` in actor order; the restored sole actor then
draws 3 and 4 without a duplicate. Removing either rehand call in a separate
temporary compilation makes the test fail. Trace SHA-256:
`eaac14ab163178cc3ba2454ef60918a6a087c3ff2585bcc934c2f0851471f203`.

This fixture does not attest other lent resources, a production world, or
worker performance.

## Entity network IDs

The same opt-in owner path lends entity network ID blocks to the actor's packet
and world callbacks. It starts with the global actor's native counter at 0.
A new owner is supplied before world work if the sole actor changes during
the global phase. Every barrier, even without an ownership change, collects
shared strides and replenishes blocks in actor ID order. Retired actors'
allocations also count toward the next ID; their blocks are not passed to
an heir.

`RegionEntityIdsTest` checks one and four Java workers against the same
35-line trace from both original Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
and `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`, each at one and four Calx workers.
The scenario covers a mid-tick transition to shared allocation, a stationary
barrier refill, a retiring actor that overflowed its block, and a retiring
sole owner. The first ID after the retiring shared actor's last stride
(`2334`) is `2335`. The trace SHA-256 is
`86f9fbdfbcf8fef79dde8476679123489aeb7948a8ed78eac4d60106474f38df`.

In each isolated pinned checkout, copy
`tools/reference/region_entity_ids_fixture.calx` from the Java project into
`src/`, then run `calx build src/region_entity_ids_fixture.calx -o region-entity-ids`
with Calx `34c6db6258fa` and LLVM `23.1.5`. Compare its stdout against
`src/test/resources/calcite/runtime/region-entity-ids-26.4.1.txt`. This tests
the counter lifecycle, not the production server, command-time allocation
or hot-restart transfer.
