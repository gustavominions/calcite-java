# Native timed written-past recovery: bounded scalar scoreboard

Source CAL-3247 / #1838 at native 0a957126:
`storage.rescue.older_than_world` uses a nonempty ordinary saved file's
mtime strictly greater than the timed mark's own mtime, in milliseconds.
`world.scoreboard.objective_tag`, `score_tag`, `assemble` and
`take_save` supply `data/minecraft/scoreboard.dat` as stock saved data.
Native assembly omits empty sections and dummy/zero defaults; the
existing Java command owner also emits explicit dummy and empty sections.

The narrow timed recovery validator admits only that current GZIP
scalar scoreboard envelope, on both pending and current bytes:
- Plain short scalar objective names with unique identity, dummy
  criteria (optional/default), literal string display names and the
  ordinary integer/hearts render/true auto-update fields.
- Unique short scalar holder/objective pairs referencing existing
  objectives. Nonzero IntTag score or omitted zero; optional true
  Locked. No score display or number-format shapes.
- Ordinary list/sidebar/below_name display slots referencing existing
  objectives; omitted or empty sections are allowed. Teams must be
  absent or empty; rich content, custom criteria, arbitrary extra
  data or partial duplicate/orphan records remain refused.

A separate canonical scoreboard checksum and original raw SHA-256
row in the marker-bound timed-past.bin preserve all earlier admitted
sidecar formats when this family is absent. The initial retained vs
restore decision remains immutable even after a changed file's mtime
passes the mark. Existing exact original/journal alternative check,
synced before-image and staged write/read-back/archive, level identity
and exclusive world owner are unchanged. No live scoreboard or
command permission changes, generic saved data, provider or mark-all
metadata expansion.

The JDK21 disposable test uses eight actual scalar scoreboard
command saves per fixture: two objectives, two holders (one fake),
two displayed slots, negative and zero-omitted scores, later value
updates or full removal. Exact earlier/equal/later mtime choices,
private copy, actual cold scoreboard read and every tracked raw
packet are compared against the original command owner's packet
snapshot. The empty scoreboard and source-shaped sparse default
omissions (derived from those actual values, not claimed as native
binary output) agree as well. Complete physical first apply with an
earlier raw file resurfacing at later mtime, and real interruption
of an ordinary mixed command+scoreboard saver after the command is
published but before scoreboard replacement, resume with exact old
before-images, journal and witness. Eighteen shape/unknown-image,
missing/empty, generic/all-mark and before-image/witness refusals
preserve the source. This is a guarded source-derived physical Java
fixture, not a native executable or power-loss claim. Teams, rich
formats/criteria and broader saved-data/journal origins remain out.

Follow-up: [plain default-policy teams](JAVA-NATIVE-TIMED-PLAIN-TEAMS.md) now admits the guarded literal team rows and color sidebar slots in the same exact scoreboard witness. Other teams, rich content and non-default policy remain out.
