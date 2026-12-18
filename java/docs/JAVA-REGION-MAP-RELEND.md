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

Only the map counter is wired through these boundaries. This fixture does
not attest other lent resources, a production world, or worker performance.
