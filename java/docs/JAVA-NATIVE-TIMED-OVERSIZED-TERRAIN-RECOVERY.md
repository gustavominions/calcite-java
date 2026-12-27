# native timed written-past: newest oversized ordinary terrain

CAL-3247 / CAL-3267 (#1838) at native 0a957126.
`storage/rescue.calx::older_than_world` uses the signed i32
region-slot timestamp, compared >= the marker's second. Its
separate oversized check asks only about untouched positions
where the readable fallback will not go back. An already
readable later world slot makes the omitted newest record
irrelevant. When the fallback can go back, `kept_as_saved`
compares its LastUpdate strictly against the world's current
LastUpdate: a strictly newer world body stays; otherwise the
latest readable journal body is restored. The latter remains
an oversized omission even if recovery writes a later header.

The Java cold owner admits this slice for one complete
ordinary timed saver at existing inline stock terrain paths
of Overworld, Nether or End. Every newest oversized journal
record must follow a strictly older readable same-slot
record within that saver, have valid inline compressed
framing and encounter the existing inflated-size quota.
Every targeted current slot must already be readable
inline, with typed current position, DataVersion and
LastUpdate. No older-only omission without fallback,
superseded oversized history, external or missing current
body, non-terrain or unknown/custom paths, provider pin,
multi-journal timed cut or -all oversized mark is admitted.
Earlier ordinary unmarked oversized recovery is unchanged.
The separately documented mixed command-storage slice now
admits exactly the existing minecraft command-storage file
alongside this terrain, with additional cross-file fences.
A separate wholly oversized-only read-only slice observes
existing inline slots without any fallback/replacement;
a separate terrain-only mixed slice now permits them
alongside readable replacement slots, with distinct read-only
header/body witnesses. A separate slice admits only an exact already-later current
minecraft command-storage file as read-only data; other or
not-strictly-later saved files still refuse.

Initial native header-kept slots suppress the newest oversized
notice. Earlier headers with strictly newer LastUpdate keep
their exact world body but still report the oversized omission.
Earlier or signed-negative headers with equal/older LastUpdate
restore the exact readable journal fallback and report it as
such. The native initial retained order is persisted in the
existing attempt marker. A new independent sorted
oversized-newer SHA section of the timed sidecar binds the
subset suppressed by the header test, including the empty set.
The terrain witness binds each targeted original raw encoded
slot even in this homogeneous timed case. Previous sidecar
formats remain byte-identical without timed oversized terrain.

On resume the first exact selection is authoritative: a
later timestamp on a restored readable fallback, or its
resurfaced original body, is not a receipt for the omitted
newest record. Retained slots must still match original raw
bytes; their actual/kept header classifications are checked
against the persisted suppression subset. Replaced slots
must be original or intended bytes, with exact kept MCA
before-images for applied cuts. Corrupted witness, unknown
raw slot, missing prior, forged suppression or changed
retained header refuses. Exact Anvil global/dimension pins
are rechecked after before-image hook and through retirement;
the resulting inline bodies are also rechecked after the
final before-image hook and before/after durable region sync.
The original complete journal (including every >32MiB record)
goes into the attempt before archive retirement and remains
byte-identical. No decoding/installation of oversized bodies
or arbitrary recovery scope is added.

Physical JDK21 fixture starts with ordinary real Anvil terrain
and wraps five valid current stock NBT compounds in inline
compressed streams with a 33,600,000-byte trailing array.
It tests two header-newer suppressed positions (equal/later),
one earlier-header strictly newer LastUpdate retained with
notice, two earlier/signed-negative restored fallbacks (one
equal LastUpdate), and two ordinary siblings in two region
files. It verifies raw source/copy/cold bodies, untouched
neighbor/level, retained signed timestamps, exact original
MCA before-images and journal. Empty/all suppressed variants
check the explicit subset witness and retained journal.
Five actual stopped child processes cover marked-only, after
first real region publication before second, post-publication,
moved journal before archive, and resurfaced original body
under a later header. Twenty-three refusal controls cover
missing/external/malformed/no-fallback-plus-not-later-saved-file/superseded/mixed
and -all records, pins, unknown bodies, damaged/missing
kept images, corrupt/forged witness, retained header drift,
changed log and provider/body drift during/final callback.
This is source-derived physical Java evidence, not an actual
native process or power-loss kernel simulation; broader
marked oversized paths remain outside this bounded slice.
