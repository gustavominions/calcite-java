# Trusted local FULL chunk session expiry

Native `0a957126` `plugin.service_host.ServiceHost.barrier_after` /
`settle_owners` (CAL-2714) drops attached owners' sessions when reported
in `Departures.chunks` and absent at the final Finder cut. A chunk that
left and is present again at the barrier keeps its logical data; saved
records survive either way. Previously the trusted Java host exposed
`forgetChunkSession` but its ordinary online world never invoked it.

The existing verified vanilla-only, non-replay stock factory binds its
actual stock dimensions' FULL exit receipts to the trusted JVM callback
owner. At the settled owner cut (and before the next trusted tick), recheck
that exact level's `fullResident` state and batch the absent signed
world/position IDs. Each existing loaded plugin's transient map is
filtered once; its saved map, quota accounting and other owners remain
unchanged. A re-held position survives; same coordinates in another
dimension cannot be confused. Detach on owner stop; currently held records
remain available through existing unload semantics. No new handles,
tickets, region reads, plugin or guest data authority, capability, or ABI
is exposed. Native unobserved/fresh 600-tick attachment handling, task
ownership, dynamic provider worlds, and guest lifecycle are outside scope.

The native fixture `trusted_chunk_session_expiry_fixture.calx` runs actual
ServiceHost/Store/barrier_after with explicit Finder snapshots and native
Saving, on two plugins and three locations, including `(-33,64)` in both
Overworld and Nether. Compile from native `src/` using Calx `ff3db0fa`,
LLVM 23.1.5, then pass a fresh fixture directory. It observes twelve rows
(initial, reentered, departed, repeated, returned, cold; two IDs each).
The six real saved native regional plugin files are 543 gzip / 465 raw NBT
bytes total, containing only counters 51/52/53 and 61/62/63.
SHA-256 over lexically sorted relative path + NUL + exact file bytes:
`53ca6488fbe81c7876fa7f972e12eb01980dc32ebfff369383691a4050436cf7`.

`TrustedChunkSessionExpiryTest` uses actual `OnlineWorldFactory`, three
physical Anvil FULL positions, real UNKNOWN expiry, immediate same-position
rehold, the existing trusted `PluginCohortCallbacks` cut, and two isolated
SPI JARs. Native and Java data outcomes match all twelve rows, with no
unrelated or cross-dimensional eviction. It verifies exact saved CJP1
payloads before and after cold startup (12 saved-record checks), all three
cold region slots, and absence of transient records in the saved images.
Requires the ordinary stock play assets. The Java and native file formats
are distinct; the counts and payloads are the matching owner behavior.
