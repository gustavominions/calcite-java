# native timed written-past recovery: existing stock scheduled events

CAL-3247 / #1838 at native 0a957126. The native
`storage.rescue.older_than_world` ordinary file predicate is a
nonempty current file with modified milliseconds strictly greater
than the timed mark's own modified milliseconds. Selection is
sealed before publication; the exact initial raw file digest and
before-image remain mandatory on interrupted cold recovery.

`world.scheduled.saved_id` names
`data/minecraft/scheduled_events.dat`. Native `TimerQueue.packed`
emits `events`, a list of exact long trigger times, string event
names, and a compound callback (type and canonical identifier).
The actual stock schedule command in `server/network.calx` names
a function by its full ID and a function tag by # followed by its
full ID. This case admits only that existing current stock file,
with exact DataVersion/data envelope, recognized
minecraft:function / minecraft:function_tag callback, name
matching its reference, no unknown fields or partial/numeric/alias
normalization, and exact queue loadStrict/packed round trip. The
native sorted trigger order, same-time insertion order, and
unique name/time pairs are kept; the canonical empty list is valid.
No function catalogue lookup, function execution, guest callback,
new saved file, provider, arbitrary path or broader command
authority is introduced by this validator.

The existing timed-past.bin witness gains a sorted and independently
checksummed scheduled-events family for that exact file. Earlier
formats stay byte-identical when it is absent. The original raw
before-image witnesses, marker/level/lease, retained original
versus current journal-image admission, and durable replacement
verification are unchanged. Mixed existing command-storage remains
within the same supported complete stock saver.

The JDK21 fixture uses a real selected world datapack and actual
StockFunctionCommands schedule entry on the world-owned
StockFunctionSchedule, with append/duplicate/replace/clear,
equal-time function and tag callbacks, and an unchanged non-op
control. Two physical checkpoints per fixture have exact first
and final synced journal bodies; an additional fixture clears the
last ordinary function and saves a canonical empty queue. Earlier,
equal and later physical mtimes verify private copy and cold
owner opens, exact raw bytes, event IDs and order of due
references (observer only, no callback execution). The exact
stored before-image, journal and marker witness survive a completed
publication with the original bytes resurfaced at a later time,
and an actual mixed command/schedule interruption after command
publication before schedule publication. Twenty-three malformed,
noncanonical, foreign scope, missing, pinned, unknown-current,
kept-before-image and witness controls fail closed and preserve
the real files. This is a native-source-derived physical Java
owner comparison, not a native binary or power-loss proof.
