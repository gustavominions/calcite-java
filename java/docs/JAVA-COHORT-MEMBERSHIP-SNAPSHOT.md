# Reuse cohort membership snapshots

The prepared cohort owner repeatedly enumerates admitted peer slots during
its normal tick and event handling. Membership changes much less often
than those enumerations. Keep the immutable insertion-ordered membership
list up to date when a slot is added or removed, under the original
monitor. All readers still use the same synchronized snapshot method.
The list's elements remain the original Slot objects; owner, finished,
closed, and other mutable lifecycle state are not frozen or copied.
Stopping/admission decisions, authentication and publication are unchanged.

`CohortMembershipSnapshotTest` exercises the actual private membership
container: concurrent ordered adds/removes, retained immutable snapshots,
mutable slot state and stop behavior. Both reference and candidate passed.
PreparedLocalSlotTest, PreparedLocalPresenceTest and PreparedOverworldTickTest
also passed on the candidate. `PreparedOrdinaryHelpTest` has the same existing
command-list mismatch on reference and candidate; this patch does not
address that unrelated behavior. No official multiplayer/client proof.

## Scoped membership microbenchmark

`CohortMembershipBench` invokes the actual private membership container
via the same method handles in both builds, exercises one membership
rotation per 256 reads, and checks ordered membership and lifecycle.
Java 21, CPU1 pinned, 128–384 MiB heap, ActiveProcessorCount=1; A/B/B/A
independent JVMs, eight warmups and twelve measured samples of 100,000
snapshot reads each. Median of per-fork medians:

| Members | Thread CPU ms, before → after | Allocated bytes, before → after |
| ---: | ---: | ---: |
| 1 | 1.847 → 0.721 | 4,856,304 → 75,072 |
| 16 | 6.113 → 0.880 | 18,456,304 → 200,192 |
| 64 | 22.195 → 1.373 | 56,856,304 → 500,480 |

64-member enumeration is about 16.2× faster here, 99.12% less sample
allocation. Digests agree across all four forks for each size. This is a
membership-container result, not measured TPS or whole-server speed.
Churn-heavy cases have a copy per successful add/remove, so performance
requires reads outnumber changes as in this workload.

Run `calcite.runtime.CohortMembershipBench 64 100000 256` against separately
compiled builds, with the same JVM CPU/heap configuration. Try 1 and 16
members or a different rotation interval. The standalone membership
regression does not require a registry snapshot or real client.
