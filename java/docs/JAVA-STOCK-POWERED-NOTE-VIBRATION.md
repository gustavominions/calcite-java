# Source-less powered note block to a held ordinary sensor

Source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/world/block_updates.calx` (NoteBlock rising neighbor signal and
play_note), `src/world/game_events.calx` (post), `src/server/listeners.calx`
(collect_in_range), `src/server/level.calx` (region_has_occluder and
vibration_add_candidate_fast), `src/world/vibrations.calx` (Selector.try_add,
frequency and event/listener radius).

A real ordinary rising redstone note block still queues its usual block
event, even where the vibration path refuses. Where the native play guard
accepts, it can now deliver exactly the source-less NOTE_BLOCK_PLAY event
at the note block's center, before setting its powered bit. Manual note
tuning, player hits, guest events and other emitters do not use this
callback. Same stock vanilla-only non-replay owner gate as
JAVA-STOCK-SAVED-VIBRATION.md.

Only a unique canonical ordinary sensor row in the source's held column
is admitted; no calibrated, shrieker, other block listener/catalyst,
non-block-ticking/absent source-dispatch column, or adjacent resonance
path. Require the entire radius-16 source dispatch cube of FULL
block-ticking columns and no stock wool in its relevant saved sections,
so the native region_has_occluder predicate is false: no ray or guessed
line-of-sight shortcut. If wool exists anywhere in the cube, decline even
if the native ray might have succeeded. Malformed/duplicate rows or
unsupported geometry are not changed. Native listener range uses integer
block distance <=8; this slice excludes zero distance. Busy and
non-inactive sensors refuse. An ordinary saved selector uses the exact
same-tick nearer-or-equal-higher-frequency rule; past or future selected
ticks are unchanged. The source UUID and projectile owner fields are
absent, not fabricated. The candidate is durably stored by the existing
held block entity editor; actual vibration turn selects only after that
tick and then uses the previous saved ordinary-sensor owner.

Validation:

* Native source extraction `tools/reference/reproduce-stock-powered-note.sh`
  directly runs Selector.try_add and the pinned frequency, notification
  radius and listener radius functions. 676 rows (675 pairs of selected
  tick/distance/frequency, plus native 10/16/8). Java
  `StockSavedVibrationOwnerTest --note-reference` matches bytes:
  SHA-256 `9a8824e804d82cb5a0ba816498f5c45200de0c28a8de0a3aa71f277e660e5a71`.
* `tools/reference/stock_note_vibration_tags.py` verifies the supplied
  pinned stock JAR and inner server JAR hashes, reads actual
  occludes_vibration_signals → #minecraft:wool and game_event/vibrations
  tags, checks note_block_play membership, then emits all 16 wool IDs.
  Java `StockSavedVibrationOwnerTest --note-tags | sort` matches all
  names exactly, SHA-256
  `bace0baf863cbd1d87fc27fdc3c3e8bedabd62d6e6cbcab6c10b6261bd5615ea`.
* The combined StockSavedVibrationOwnerTest passes 11 actual ticketed
  held-body Anvil fixtures and 13 source-format particle bytes. New
  physical fixture places three actual note blocks and powers them via
  redstone block edits: covered/direct play and a wool-containing cube
  refuse, farther candidate is replaced by nearer in the same turn,
  identical-distance/frequency tie retains the first, later tick and
  busy listener refuse. Same-tick tick leaves selector untouched;
  next turn creates two native-format particles and delay1. Cold
  reopened current arrives with another exact particle, power12 and
  frequency10, one dry level draw, and physical 30-tick active queue.
  Existing LiveNoteBlockHeadsTest passes seven native head placements,
  three ordinary tunes, seven skull saves, custom sound and powered
  block event deduplication.

Not a generic game-event dispatcher, multiple/listener-index ordering,
occluding-ray implementation, source attribution, entity listener
(allay/warden), calibrated admission, cross-column recipient, player,
projectile, plugin, debug event or full playability parity. No performance
claim.
