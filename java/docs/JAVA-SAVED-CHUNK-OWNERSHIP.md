# Saved chunk snapshot ownership

A detached packet keeps newly allocated section bytes and light arrays
instead of copying them a second time. Filtering one packet's immutable light
snapshot can also share its internal arrays. Public constructors and getters
still make defensive copies; mutable light layers never directly lend their
arrays to a packet or to saved NBT. Packet encoding, Anvil compression,
durability and validity checks are unchanged in this patch.

`SavedChunkLightPublishBench` loads twelve 24-section chunks with 52 mixed,
present sky/block layers from Anvil through the real stock ticketed loader
and encodes the projected packets. OpenJDK 21.0.13.1, CPU 3, Linux ext4,
192 MiB heap, three paired JVM forks, median of fork medians. Timed rounds
10–24, 60 loads per round. Fixture creation and exact comparison are untimed.

| Fixture | Allocation bytes/chunk before → after | Thread CPU µs/chunk |
| --- | ---: | ---: |
| No block entities | 2,126,046 → 1,857,628 | 592 → 553 |
| One NBT-bearing sign | 2,477,659 → 2,211,960 | 789 → 642 |

The 266–268 KB/chunk reduction repeated across paired forks. Wall time
was within a few percent here and not a release or server-throughput claim.
Both fixtures matched exact packet digests across builds:

* No entities: `b6d2d2b66d707315bfbc2a0a1990f05317d64058dcd9729119814aec66bb5283`.
* With a sign: `5bbf3e9b64645a433ac6b50b940444d8bca38a451f9bdc54bc58b900c0504be8`.

Compile the benchmark against the production classes and the
`SavedWorldStartTest` fixture class. Pass a disposable ext4 folder to compare
full load and encode; add `resend` as the last argument to measure encoding a
previously loaded packet again.
