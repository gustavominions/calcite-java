# Ordinary save refusal isolation, not provider-ended lifecycle

Source: upstream #1844 (CAL-2892/D2673), merge
`07f44f15fd9035fc33cad65eef1bf87ca5a8e119`. The native server now keeps
saving ordinary players and unrelated worlds when a storage provider
has ended, and a save rejected by the host's own checks no longer
prevents later saves of the same chunk.

The Java provider counterpart is not yet an actual world/storage owner.
`CalciteV1StorageSession` owns a detached trusted-worker session; its
write contract requires a caller-supplied already-synchronized mutation,
and its class owns no filesystem. The existing
`SavedWorldStart.openStockChunkStorage` binds ordinary Anvil storage,
and the root `StorageProviderPin` refuses provider-owned worlds rather
than generating over their unread records. It would be incorrect to
simulate a terminated provider with a failing ordinary file and count
the native provider lifecycle as ported.

There is a real narrower ordinary host/save analogue: the chunk
adapter rejects a mismatched position/version before side effects and
does not globally fence a purely preflight failure. The grouped
ordinary player checkpoint can reject one player's invalid progress
target before journal/primary publication, and that player's failed
session is tracked by UUID. An existing separate TCP fixture also
covers failed ordinary player departure with a healthy peer.

`OrdinarySavePreflightIsolationTest` exercises the actual local
stock owner and serial storage lane without any listener, authentication
service or fake provider:
- Two real prepared local player sessions, a real existing stock Anvil
  chunk, a valid rescue journal. A mismatched terrain DataVersion is
  refused; physical region bytes and journal remain unchanged.
- The first player's admitted progress destination is then made a
  directory in the fixture. The real grouped player checkpoint
  refuses, no NBT/advancement writes or journal batch occurs, the
  invalid target is not replaced, and only that failed UUID remains
  fenced until a cold world open.
- The second player's actual drained family is saved through the
  same serialized storage lane and rescue owner: NBT, statistics and
  advancements. The healthy UUID is released for re-admission.
- The valid save of the same terrain after its initial preflight
  failure succeeds with exact raw terrain bytes and unchanged adjacent
  terrain. A real world time/clock checkpoint also succeeds after the
  per-player refusal. Three admitted journal groups record only
  the healthy player, terrain and world metadata; no rejected key or
  payload is admitted.
- The failed player session prevents the clean drained checkpoint from
  retiring the healthy journal. A controlled fixture restores the
  previous healthy file/terrain images; actual cold recovery restores
  every accepted player's data, terrain and metadata byte-for-byte
  and archives its exact journal. The first player's prior file family
  and unaffected neighbor remain unchanged.

Passed against the integrated Java stock owner on Linux JDK 21 with
assertions enabled. No production changes are needed for this ordinary
preflight contract.

Not implemented by this test: provider instance re-open/rehydration and
per-world ended state, unavailable-provider reads, durable provider
mutation chains, blocked/timeout accounting, out-of-order worker
revision admission, provider-specific journal compaction and refusal
reporting, persistence of unrelated provider worlds, or native hot
restart behavior. Java still intentionally fences an ordinary world
owner after a possibly partial terrain/entity/metadata write, which
is not the same as an ended independent provider. That safety invariant
must not be relaxed to mimic CAL-2892 without the real provider owner.
