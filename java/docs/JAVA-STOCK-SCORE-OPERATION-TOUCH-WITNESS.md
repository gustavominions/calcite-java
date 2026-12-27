# Native ordinary score operation touches

Sources: `src/server/network.calx::operate_scores`, `score_of`,
`shown_of`, and `src/world/scoreboard.calx::touch`, `set_value`,
`score_changed`, `score_tag`, `take_save`. This advances the actual
stock scoreboard owner (#1787), not the missing regional loan/UUID
gameplay architecture.

The previous delta path covered only scores that both already existed.
Native operations touch the target before iterating sources and each
source before accessing it. A newly made score is locked zero; a source
that is merely read is not sent, even when tracked. The first target set
consumes its fresh sync obligation; each actual changed/tracked value
then sends its native per-iteration score body. Swap sets target then
source, including the fresh zero case. An aliased target/source is fresh
only on the target's first access. Source-only rows remain durable after
a successful command.

The existing static no-auto-update path now stages these missing
ordinary writable score keys without republishing objectives or slots.
New rows follow native default fields and JavaHashMap order. Existing
permission, recipient, read-only source swap prohibition, physical
before/after journal, and rollback fences remain. A native failure can
leave an in-memory partial touch or changed score before its later
save, but Java deliberately retains the stronger existing all-or-no
physical checkpoint on failure. Missing read-only/dynamic holder
admission and auto-update fallback are unchanged; no new UUID/entity
resolution, access or orphan behavior is installed.

`StockScoreOperationTouchOwnerTest` opens real saved data, checks the
eight raw native-source-derived SetScore bodies (wire SHA-256
`d99feddb360ffc95cd2696edc5cf94566c8b69b63c6e15f95dd548fe21a1be2b`),
nine physical journal records with exact current bytes, fresh/native
row fields and order, zero unchanged/no publication, source-only zero,
same-key alias, multi-source access ordering, hidden rows, failed
division after a staged change, failed fresh division, read-only
source swap, permission, denied-write rollback and a cold reopen.

The older 3,072-score actual-owner A/B fixture retains its 23 native
delta bodies / 336 bytes and its seeded physical SHA-256
`4df634db0cad6d1cf8a5708c1def35c07d103eb5f881e3f99eedf4fef69840d2`.
Its explicit missing-source test now witnesses the additional durable
zero row, i.e. 19 journal records instead of 18; auto-update keeps the
same pre-existing fallback. These are source-derived exact scoped
witnesses, not a fresh native process replay or full scoreboard parity.
