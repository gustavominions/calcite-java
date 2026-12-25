# stock scoreboard visual commands

Current Calx source 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0, compiler ff3db0faa92327a95489169732761d34c24ce9a7.

On the existing operator scoreboard owner (permission 2–4), objective
render/display name updates now emit the tracked objective's Update packet
only, rather than removing and rebuilding other tracked objectives. Unchanged
render/display name/auto-update values are native silent no-ops. The existing
auto-update field is toggled and persisted; this is not a claim that all
sources of scores implement the native holder display update.

The same owner accepts the native objective and score number-format commands
(blank, fixed static literal, styled static color and the five ordinary style
flags, and clearing), and score display names (static literal, style and extra
components, or clearing). Fixed text/display names reuse the existing static
team text codec. Styled formats use the native style field order/canonical
values without dynamic components, click/hover actions, custom font or other
unsupported style fields. Existing permissions/selector resolution and command
tree are unchanged. No new recipient eligibility or unsupported entity target
support is claimed. Only tracked objectives send deltas; same number-format
commands still send a delta but avoid a physical write if data is unchanged,
and repeated score display names send no packet unless a fresh score was
created. A fresh score is zero and locked. Native feedback keys are checked;
full translated feedback/body and live selector/chat formatting are not
claimed.

The benchmark-free interoperability test initializes a real saved scoreboard
using the native fixture's initial packed data, executes 28 commands, compares
all 21 raw native protocol 779 changed bodies (no normalization), all 28 logical
packed states, and 21 exact current-tick physical rescue-journal batches with
the Java saved bytes. It also verifies no-op persistence, refused dynamic
routes, unchanged permission 1 behavior, cold recovery and stale-write
rollback. Logical objective/score rows are compared by key because the
existing Java flat score storage differs from the native grouped holder order;
this is not a claim of byte-identical native save serialization. The native
fixture uses public Scoreboard, Component, Style and protocol writers and
reproduces the private server command sequence, not a running native server.

To reproduce the narrow fixture, copy
`java/tools/reference/stock_score_visual_fixture.calx` into a disposable
checkout of the matching Calx revision as
`src/rig/port_stock_score_visual_witness.calx`, build with the matching Calx
compiler, and execute the resulting program. The output is TSV command,
feedback key (or - for no feedback), comma-separated original packet hex, and
native packed SNBT. The SHA-256 of the reference TSV was
`6dc1110e4f59d36ccdbe0a2aa2fdd24f7bb6519b30680d5f1ced3c4cf78a5161`;
the Java owner test embeds the rows for standalone use.
