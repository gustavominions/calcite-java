# Stock local single-chunk resend

Native revision #1796 / D2675, source at 0a957126:
`src/server/chunks.calx::send_first_again,next_batch_at,next_again`
(blob 0182be782f8c94da89f5558a1dcdd0d52b24b6b9),
`src/server/network.calx::lit_chunks_again,send_chunks`
(75f902774fe8514ce956b6458e89014708541775),
`src/plugin/net_hooks.calx::MAX_RESEND_CHUNKS` and staged resend actions
(b315c798fb269831394c60a87052f802ce0f9a63), and `src/test/resend.calx`
(d19aadfc81987472a7d0cdcfb3727772a12831d1).

The actual shared stock sender has a separate FIFO for repeats of
already-sent columns. They remain sent for ordinary block and entity
tracking. New local requests move their unique, currently visible near
columns to the front. Normal pending chunks are first; repeats use only
their remaining quota, at most 64 per turn and 16 extra unsuccessful
probes. A not-ready repeated column rotates behind the others, and its
already-sent receipt is not retired. The 1024-entry queue refuses an
overflow atomically because the native whole-view/inventory fallback
does not exist on this owner. Resends use the existing payload budget,
batch flow and outer transport acceptance; rejection does not consume
a repeated column or its send credit. Transfer/retirement never carries
the old view's resend queue.

Only the existing trusted local Java host can opt into per-peer
`AfterTick.stockChunkResends`. There is no guest binding, new
capability, packet injection, translator or command admission. The
current already-admitted stock peer, dimension, entity and placement
are revalidated. There is no recording/replay path. The saved view's
resend lookup accepts only a current existing published FULL permit,
ordinary unprojected/unrecorded stock image, no pending saved light
publication, and a settled live light owner. No read, ticket, generation,
light propagation, or other recipient is added by that lookup. It runs
at the existing shared transport barrier after ordinary block/light
publication. The implementation intentionally does not claim the
native translated client's asynchronous per-request first/last light
step fences, whole-view resend/overflow, hot-restart recovery, or the
new `connection_resend_chunk` ABI.

`StockChunkResendQueueTest` verifies real sender normal-first quota,
unacknowledged flow credit, 17 probes for a one-chunk turn, deferred
rotation, first-priority deduplication, transport refusal, 1024 capacity
and 64-turn bound, unknown columns not reading, view retirement and realm
handoff. `PlayerChunkViewTest` still matches the independent 81-position
native ordinary join witness.

`StockChunkResendTcpTest` exercises two encrypted local synthetic
clients through the actual stock world factory, not a detached packet
sender. Both initially receive exactly 49 FULL chunks. Steve's existing
authorized ordinary setblock changes air to glowstone and back. Alex's
trusted local request duplicates the current column and asks for an
unseen far column; only the currently tracked column repeats, twice
total, each whole wire body byte-identical to its actual current
published FULL image with light. Steve receives no repeated chunk.
A 1025-entry request is refused. There are no additional inventory,
entity-removal/spawn, forget, recipient or region-ticket changes, and
both players save cleanly.

Cold Anvil reopen verifies all 24 sections' 98,304 block and 98,304
biome IDs, nonempty/fluid counts, the three heightmaps, present sky and
block masks and all their light-array payload bytes. Cold encoded wire
is deliberately **not** asserted identical to the live packet: the
existing disk palette pack compacts the now-unused glowstone slot
(4,293→2,242 section bytes), and allocated explicit zero-layer masks
(live 8001 on each light type) are absent in the saved fixture. A real
cold physical lighting owner rejects a dirty edit in its read-only
resend proof until its normal finish step, and rejects an unowned
column. This is partial source evidence, not a native full server,
translated client or performance claim.
