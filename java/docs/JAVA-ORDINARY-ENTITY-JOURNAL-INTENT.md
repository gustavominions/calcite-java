# ordinary entity journal intent

The existing exclusive stock entity-region store now captures its journal
intent together with its complete compressed physical after-images. This
does not create a new entity admission, save command, provider or combined
server-save generation.

* The three ordinary stock dimension stores bind their own typed journal.
  The entity cut captures ordered native framed payloads before opening
  writable MCA handles. A known clear remains a zero-byte journal payload;
  an absent-to-empty slot emits no journal record.
* The payloads are detached and immutable. Previewing/rebinding an intent
  only supplies the desired record tick; caller arrays and subsequent live
  entity edits cannot alter that intent.
* The actual scalar path retains its full physical before-image compare,
  clear witness and capacity preflight. It then binds the current rescue
  tick/base generation and dispatches exactly one batch through the existing
  forced journal writer. This preserves the prior scalar append order and
  tick semantics. Identical entity records retain their existing exemption
  from checksum deduplication.
* A durable journal receipt exists only after the real rotation append
  succeeds. The physical receipt is produced only after region publication,
  force and close, and live baseline acceptance requires its exact intent
  receipt. Foreign or repeated intent and physical receipt use is refused.
  A failed append never permits the actual payload publication.
* The existing separately supplied compound/generated callbacks, no-journal
  writer and managed save paths remain separate. No new async journal lane,
  cross-family commit or complete native `save_all` claim is made.

The relevant upstream split is `src/server/network.calx`:
`save_all` gathers saved entity storage work, and
`save_all_entity_chunks` first completes the prerequisite reads and then
publishes the ready entity write group. This change only supplies the
already admitted ordinary entity-region family's exact journal intent and
receipt for a later common owner.

The focused physical test captures two item rows, one clear and one absent
no-op at tick 29, publishes the exact three ordered framed rows at tick 31,
then publishes a younger cut and a repeated identical row. The real journal
is checked before physical writes, and an actual closed-journal append is
refused. Both MCA files are rewound and recovered through the ordinary
rescue owner. Payloads, clear, untouched neighbor and the pinned native
`entity_io` age transcript (10/20 → 11/21 → 13/23) are exact.

See `docs/evidence/ordinary-entity-journal-intent.txt`. This is a
component-level source owner, not a revised aggregate port or speed score.
