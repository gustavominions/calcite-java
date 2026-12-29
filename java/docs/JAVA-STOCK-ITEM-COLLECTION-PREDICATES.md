# Native stock item/page collection predicates

Calx `0a957126`, `world/loot.component_predicate/collection_holds/element_holds`
(CAL-255, CAL-355, CAL-2783). The existing stock command parser now admits
the native bounded item collections for `container` and `bundle_contents`,
and page collections for `writable_book_content` and
`written_book_content`. A contains match does not consume the tested
element; a count is the number of matching entries, not their stack sizes.
Sparse physical container slots contribute only nonempty stacks.

Nested stock items use the same precompiled count/holder/component
predicates, including actual item/enchantment tags, typed exact saved
enchantment values, damage, and the known stock AnyValue presence cases.
The bounded existing stock saved components and the typed value comparison
are reused. Nested predicate/count/size/contains terms are validated before
slot reads; a malformed inner test cannot turn into a zero-count match
through negation. Written books also support raw author/title, generation,
resolved and raw page text, and compare normalized passive text colors as
the native owner. Filtered text is not substituted for raw text.

`stock_collection_item_predicates_fixture.calx` runs native
`read_item_test` and `item_test_holds` against the 41 shared stack/test
records in the same two namespace forms. All 82 outputs match Java:
60 actual `/clear ... 0` owner queries, 22 already-typed passive styled
page projections (the live slot codec still refuses composite styled
books), six further actual execute-items read-only queries and callbacks.
The physical clear test refuses five malformed nested tests before owner
access, removes only the selected bundle and plain written book, verifies
exact recipient slots/hand state, and reopens the remaining inventory
through the real player save/stock slot codecs.

No new live book ingress, component serialization, plugin predicates,
arbitrary nested custom types, command permissions or actors are admitted.
