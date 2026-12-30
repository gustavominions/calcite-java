# Retained ordinary startup region read scope

The native `src/storage/regions.calx` `RegionStorage.read_stored`
takes the selected descriptor out of `find`, reads the actual storage
record, then puts it first in the bounded (64) LRU. Java's existing
D2670 first-level input capture opened a new MCA and parsed all 1,024
locations on every scheduled probe, including repeated absent slots.

The actual exclusive ordinary no-rescue startup capture now retains up
to 64 read-only physical MCA descriptors (shared across the three
folders per dimension). The first-level writer owns only metadata;
terrain, entity, POI, provider and peer owners have not opened. It
continues the original ticket-demand/read order, byte/receipt budgets,
and existing typed decoders. The scope ends before any actual storage
capability, write or generation owner is installed. It never negatively
caches a missing filename, and unknown physical identity, external
streams and invalid headers use the previous reader.

Each positive capture reads the actual selected body, compares the
selected location and timestamp from the held physical header, then
rechecks file identity, extent, mtime and external absence. A changed
name/header invalidates the held descriptor. There is no time/size-only
authority: later ordinary admission still reopens and compares the
whole raw body, and sidecars retain the existing exact identity and
raw comparison. No ordinary writer, close/force, recovery, provider
or journal rule has changed.

## Physical evidence

`OnlineFirstLevelRegionReadScopeTest` runs a real held first-level
storage lane: the same 25 signed stock FULL ticket columns, 25 current
entity sidecars and 25 current POI sidecars spanning four regions per
folder. No physical region or level change during preparation and
readmission. Both baseline and retained scope emitted identical source
and packet SHA-256:
`d525419f5081402febd0fb5b62365e4fe91c992efd07480b3a37149141644bca`.

JDK21 JFR actual MCA reads, same fixture:
- complete 8,192-byte headers: 562 to 12 (97.86% fewer)
- actual read bytes: 4,614,053 to 112,974 (97.55% fewer)
- read events: 762 to 1,361 (additional narrow physical slot checks)
- single instrumented elapsed sample: 175.23 to 142.84 ms. This is
  not a statistically established speedup, a Calx timing, or a TPS claim.

`StartupRegionReadIdentityTest` verifies same-inode/extent/mtime header
swap, replacement name with original bytes, orphan external refusal,
66 physical signed regions and exact reopened original. The existing
pinned native `stock_first_level_decoded_body_fixture.calx` reference
regression passes unchanged: 294,912 cells, native raw/body/light/
heightmap comparison and 19 positive one-use handoffs; changed, unheld,
unlit and withdrawn controls remain. No broader native asynchronous
retained writer, provider or late-file scheduler parity is claimed.
