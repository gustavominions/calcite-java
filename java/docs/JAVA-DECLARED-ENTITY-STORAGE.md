# declared named entity sidecars

CAL-1592's custom entity base codec, and CAL-2676's declared type facts, are
specified by `world/custom_entity.calx` (BODY_KEYS, load_onto, saved),
`world/body.calx` (load_from, SavedBody.save_into), and
`world/entities.calx` (unsaved). A plugin entity's type's name, UUID and
ordinary body are saved; the keys not owned by the common Body are retained
in their read order. Its type dimensions and flags are facts of the selected
registry, not fabricated from saved fields or a vanilla surrogate. The
per-type no_gravity fact also applies when loaded. A declared type marked
saved=false is not eligible for chunk persistence.

`ItemEntityAnvil.declaredStorage(registry)` binds an explicit local named
holder to the existing storage/journal owner and one immutable registry.
The ordinary stock storage owner, loader and tracker are not changed.
Named records have their actual selected type, name, UUID and optional typed
declaration, not a network/tracker entity ID. A strict local read validates the
canonical name and UUID, accepts the ordinary complete numeric body fields,
reuses the existing motion, rotation and number codecs, preserves non-body
tags, and saves the common fields in the native format. Supported passive
name and compound/SNBT custom data are normalized; unsupported/partial
name/vector/custom data are refused. Stock records are opaque and written
unchanged. No missing UUID is generated and no player/unknown/unsaved type
is admitted. Passenger trees and a custom entity's Team field require
separate owners and are refused rather than dropped. One captured chunk
also refuses duplicate UUIDs and records belonging to another chunk; no
world-wide UUID or rider census is claimed.

The holder's capture and named records carry its identity. A foreign holder
or previous registry cannot publish them; a reopened record resolves its
name against the newly selected registry. Publication uses the existing
ItemEntityAnvil source digest, region preflight, journal and begin-write
callback. Callers still own the exclusive world lease/storage lane and
uncertain-save fencing. A rejected capture never deletes an unsupported
record. This is a saved-record prerequisite, not live custom entity
construction, spawn, AI, metadata synchronization, ticking, rider/team
settlement, permission/ABI changes, or client admission.

DeclaredEntityStorageTest verifies all 163 stock name/ID lookups, a real
mixed wisp, pig and anchor entity sidecar, native common-body field vectors
(including bounded motion, angles, numeric tags and forced type gravity),
kept plugin/unknown keys, root field preservation, byte-identical stock row
and untouched neighbor record, repeated named NBT byte stability,
registry reorder/rebind, and explicit stale/foreign/UUID/unknown/rider/team
refusals before publication. A raw unsupported entity sidecar remains intact.
Seven existing regression tests pass, including the native CAL-3074
two-dimension pause/repair analogue, five exact saved orb motion rows, and
the ordered stock tracker/Anvil reopen fixture. The new local sidecar fixture
is source-derived, not a fresh direct native custom-entity execution.
