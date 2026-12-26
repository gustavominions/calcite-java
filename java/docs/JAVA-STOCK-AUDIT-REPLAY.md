# Private stock owner replay witness

The opt-in Java stock view audit records owner observations rather than captured world or packet
bodies. Ordinary recording and the public replay entry keep their previous behavior.
The public replay entry refuses diagnostic tags before materializing a world copy. Only the
package-private fixture runner enables the audit reader.

The private fixture uses the ordinary TCP listener with two encrypted synthetic clients,
the real saved-world factory, a saved Nether view, default stock locator names, no commands,
and an explicitly disabled `spawn_mobs` rule in **both** worlds. It captures a physical world
snapshot and reopens a separate copy. It does not substitute IDs, holder epochs, chunk bodies,
positions, batch order, or packet output. It is not official-client acceptance.

- 248: actual per-connection ready/miss, arrivals and accepted batch positions.
- 249: actual authoritative FULL publication after light admission and document writes.
- 250: actual queue turn, demand, attempted/submitted work, capacity and FULL observations.
- 251: actual Future admission, completion observations and withdrawal; early completions
  remain hidden until the recorded observation, and replay can wait up to ten seconds per
  matching already admitted Future. Missing or incompatible Futures fail closed.
- 252: actual owner placement begin/poll/result/commit and session open. Final network options
  are not assumed to mean that the world owner already committed placement or opened Play.
  Commit verifies admission, calculated identity, dimension and pose.
- 253: actual healthy final owner drain and its ordered shutdown roster. The private runner
  closes the real players and world, regenerates the plain stock departure/terminal packets,
  and consumes the remaining Future observations before reporting. EOF is not a drain.

The private runner also executes the live owner locator projection at the actual tracking phase,
rather than copying its outputs. This fixes two missing waypoint packets in the controlled witness.

The test compares every packet checksum and associated log recorded by the owner tape, including
opt-in shutdown packets, while the readiness and work receipts are consumed in their real owner
order. It compares the decoded saved player tag trees separately. That is not an archivally
identical save: compound insertion order and compressed files can differ even when the complete
tag trees compare equal. No packet stream is normalized to obtain the result.

The mob-enabled experiment remains unproven: in one real recording the second placement was
allocated entity ID 3, while the replay generated ID 2. The commit receipt refused that difference.
No ID override was added. Natural spawns, plugin/custom locator names, regional execution,
transfers, active gameplay, locate-worker answers, official clients and full world/save byte
parity require their own evidence. Do not enable the public replay driver on the basis of this fixture.

Local witnesses of this implementation:
- 26 completed ticks, 141 owner packet comparisons, zero differences after executing the
  real locator and terminal drain. Both saved player tag trees matched, but their serialized
  compound key order differed.
- Independent capture with 2 worker CPUs and a 224 MiB heap: 25 ticks, 152 owner packets,
  zero differences including shutdown; both decoded player saves matched and both files
  happened to be byte-identical in this run.
- A second independent capture under the same bounded JVM settings completed 22 ticks
  and 149 owner packet comparisons with zero differences; both decoded player saves and
  both compressed save files matched in that run as well.
