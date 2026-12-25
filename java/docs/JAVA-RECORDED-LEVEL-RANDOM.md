# replay runtime level seeds

CAL-3075 / #1749 exposed a whole-owner replay prerequisite: previously
the stock factory obtained new independent runtime level RNG entropy both
while recording and when opening the private replay world. That is not
the saved world-generation seed, and reusing the generation seed would
change the native runtime behavior.

The real OnlineServer recording now binds the input tape to its stock
factory before any level startup. As each level is constructed, the
factory retains the **actual** signed 64-bit runtime seed and feeds that
same value into StockLevelRandom. Java metadata tag 247 records the
dimension and seed in the original startup ordering. The private replay
factory opens before the first replay tick; it therefore reads these
metadata values, rather than consuming a timed native RANDOM draw or
sampling new entropy. No seeds of the saved generator, credentials,
profile signatures or login verification data are written by this
addition. The private recording remains ordinary authorized replay data.

The tape refuses duplicate, malformed, misordered, missing or late seed
metadata, and a replay leaving recorded level seeds unconsumed is not a
successful report. Existing Java recordings without this metadata remain
readable with their previous entropy behavior; deterministic runtime seed
replay is not claimed for them. This is a Java-specific metadata frame,
not a native Calx log tag.

## actual receipt

RecordedLevelSeedTapeTest compares three exact tag 247 bodies including
Long.MIN_VALUE, zero and Long.MAX_VALUE with unchanged tick order,
rejects duplicate/late/corrupt metadata, missing/misordered/unused
consumption, and checks legacy absence.

RecordedLevelRandomOwnerTest records a real stock three-realm factory
opening and first tick from a disposable save, then opens the private
copy using actual ReplayDriver and the same stock factory, with the
live entropy supplier forbidden. Across all three realms the command,
sound and loot random values and terminal StockLevelRandom snapshots
match. The physical save/reopen gives the same native first thunder
(48043) and rain (120668) timers. No client packet comparison is implied
by this no-peer receipt.

The full encrypted two-client known-locate recording experiment
consumed the scoped tag-80 input schedule but **failed whole output
comparison**: after 15 exact initial packets, independently ready chunk
batches reordered and changed size. That is a separate asynchronous
publication/ticket-owner replay gap. The live locate recording guard,
CLI command-packet restriction and native/general tag-80 pre-copy
refusal are unchanged by this patch. No known-locate recording or
full-server replay parity is activated.
