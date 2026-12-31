# native next-tick selected slots

The ordinary scheduler now uses the source-owned sorted primitive selected
slots in Calx's `NextTicks.take_places` / `follow`. The table still discovers
the chosen slots from the existing due selection. Each slot is removed in
reverse physical order (zero first in the dedicated final slot). During
backshift, selected keys crossing the cursor are appended to the primitive
past-key list and removed afterward through the existing ordinary removal
path, including its resize behavior. Other selected keys move to their
new sorted slot. The callback receives the same key in the same ordering.
Duplicate and absent chosen keys preserve the existing Java local API.

The scratch is lazy, owned by an individual primitive tick table, reset
after each use in a finally block and grows only with the selected work.
It contains no additional authoritative map, and no thread-wide/shared
scratch is introduced. The ordinary iterator, insertion and resize path,
scheduler due/readiness/owner selection, stall behavior, callback limit,
and final `sortDue` are unchanged. No new world reads, writer or simulation
admission are introduced.

## source and physical evidence

Calx sources at the pinned upstream state, using compiler
`d41d6e119a66983359184bdde464281da7c4debb`:

- `src/world/ticks.calx`: SHA-256
  `bf6a93a770a2ba715526b30b398a7dbc023a04d8d5fc492dafe30e4ddada3877`
- `src/storage/chunk.calx`: SHA-256
  `84d15cd7b90eead3823974480571bfd9102569bc5c8ef062b07bae92f728775a`

The sealed fixture calls actual `LevelTicks.due_fast`,
`collect_fast_with_owner`, `next_ticks`, `pack` and the fresh saved
queue/unpack owner. Four trajectories cover signed chunk keys, the zero
slot, deliberate wrapping hash clusters, growth, stalled/readiness
selection, partial/zero limits, refills and cold continuation. The
384,808-byte native frame has SHA-256
`a709cc086a5f185a1837f80d6531e97ee32e0f0845d26714d64de308f3a3b9a6`.
Reproduce from the root with
`sh java/tools/reference/reproduce-native-tick-slot.sh <pinned-calx>`.

`NativeTickSlotTest` runs the actual Java scheduled owner against all
native ordered due/next/pack results: 638 chunk owners, 1,693 drained
ticks and 5,104 ordered packed-queue rows. At the cold cut it reconstructs
all queues; sixteen selected nonempty rows are physically written through
the existing canonical tick NBT and Anvil path, the file is closed,
reopened read-only and decoded before the next native comparison.
Both original and candidate recover exactly the same physical image digest
`de8ab1740f69e19945896139ad5fec0f6ff59f7f87facf3a69fb8156ebf1e94d`.
Direct duplicate/absent selected-key controls also compare against the
full ordinary iterator.

Existing regressions: ScheduledTickTieOrderTest, LazySavedTickMembershipTest,
RelocatedScheduledTicksTest, ScheduledReadinessWakeTest (actual held owner
wakes), LevelTickReadinessTest, PreparedTickChecksTest and
StockPartialChunkTicksTest (existing mixed-row refusals/cold replay).

## scoped Java A/B

`BenchmarkNativeTickSlots` uses the same four signed/wrapping native inputs
in fresh JVMs, ABBAAB (three forks per implementation). Each phase warms
30 turns, then measures 8 turns per fork; schedule/refill is outside the
timed turn. The direct phase uses 192 prepared independent tables, the
actual scheduler phase 48 prepared admitted owners, with the same
scratch reused throughout each owner lifetime. All six resulting ordered
callback/retained state digests match:
`aafaa51c4e967dfd281a549c92131f7df62db9241b09dbd0893bbde40a404e0c`.

Median of fork medians (nanoseconds converted to ms; thread allocated
bytes measured separately from wall duration in the same timed turn):

| phase | original wall ms | sorted wall ms | original CPU ms | sorted CPU ms | original bytes | sorted bytes |
|---|---:|---:|---:|---:|---:|---:|
| selected slots | 1.478 | 1.321 | 1.498 | 1.346 | 1,501,232 | 1,584 |
| actual collectReady | 24.063 | 18.112 | 13.331 | 10.230 | 4,677,168 | 4,103,472 |

The selected-slot allocation falls 99.89%; one direct wall fork is
unfavorable, so the 1.12× direct timing is not a robust whole-path result.
Actual scheduler elapsed and thread CPU fork medians are favorable in all
three pairs (1.33× wall, 1.30× CPU median, 12.27% fewer allocated bytes).
Raw results are in `evidence/native-tick-slot-java-ab.tsv`. This is
component-level Java versus Java evidence only: no Calx end-to-end,
whole-server, or broader scheduler parity claim.
