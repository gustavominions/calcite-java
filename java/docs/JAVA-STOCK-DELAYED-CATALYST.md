# stock saved delayed catalyst cursors

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/sculk_spread.calx:update_cursors_with,update,cursors_tag,ChargeMap`
and `java/object_set.calx:mix,array_size,max_fill`.

The actual held catalyst block entity now consumes a canonical saved
cursor turn when every positive near cursor is still waiting on a
delay. Far positions (Chebyshev distance greater than 1024) are dropped,
zero-charge cursors emit local level event 3006 data 0, and a delayed
cursor's delay decrements without an RNG draw or block spread. Charges
at the same position combine when their sum fits 1000, keeping the
earlier cursor's decay and facings and sooner delay; an overflow
retains both, selecting the smaller as the representative. Aggregate
events use the source's Vec3i hash mix and descending fastutil open
table order, including rehash on the 25th distinct position.
Unknown facings omit a remaining charge event; known facings encode
the native log1p charge level and direction mask. Effects are published
in source order after the current Java owner's physical cursor save.

The whole turn is preflighted. If any positive near cursor has no
delay (requiring the unported spread, charge use, or movement), or a
canonical stock tuple cannot be safely read, no row is changed and
no event is published. Malformed/unknown guest tags and wrong or
stale block entities are not silently normalized. This does not
implement positive due cursor spread into exposed material. See
JAVA-STOCK-SEALED-CATALYST.md for the bounded sealed active turn. The delay-only owner is wired
to the ordinary existing row-ordered ticking block-entity traversal.

`StockDelayedCatalystTest` checks 32 canonical input cursors,
27 resulting saved cursors, charge aggregation over 26 distinct
positions (forcing a rehash), two retained over-cap cursors and the
representative's face selection, a 1024 boundary, discarded far and
zero entries, missing-vs-empty facings and all physical saved rows.
The 28 real queued level-event bodies decode to the independently
computed native order as ASCII x/y/z/data rows SHA-256
`8ad01a21035648cc761724f4a6550cc87ac250a28f839bec04884bdc53c6879a`.
Frozen, mixed active, malformed and stale cases do not publish
effects or change data. Cold Anvil reopen preserves the exact
post-turn cursor rows and existing scheduled bloom release.
Seven earlier stock regressions also pass. This is source-derived
Java owner validation with actual physical files, not a fresh
native executable run. No catalyst death listener, active vein
spreading, new entity authorization or complete #1753 claim.
