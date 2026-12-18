# Stock writable and written book data

The detached items probe reads and writes the plain subset of
`writable_book_content` and `written_book_content`. It keeps page
order, raw and optional filtered values, and the written title,
author, generation and resolved flag. An empty writable book prototype
elides an equal patch; removing it still has its own patch entry.
Written books do not have that prototype.

Book titles and writable pages use their native string streams; written
pages use plain unnamed NBT text. Persistent book text has a raw
field and an optional filtered field. Prediction hashes preserve the
same record/list shape and omit default fields. The detached codec
accepts up to 100 pages, observes vanilla title and writable-page
UTF-16 limits and the written-page JSON length, and rejects values that
cannot be emitted as NBT strings. Styled or interactive page contents
are outside this slice. This does not implement live book editing,
signing or applying a predicted patch; the previous item codecs and
creative allowlist are unchanged.

`StockBookTest` checks six independent pinned Calx wire/NBT/hash
captures and canonical read/write round trips. To regenerate, place
`tools/reference/stock_book_fixture.calx` under `src/rig/` in the
pinned source checkout, with the verified local 26.4.1 bundle, and run
it with Calx. Its `R`, `C` and `E` rows are the registry fixture;
`V` rows are the test fixture.

The same sealed items corpus matches **440/1,155** against each of the
original Calcite and official vanilla references, up from 393. The
47 newly matched cases include valid book projections and the original
diagnostics for title/page limits, generation and a missing author.
There are 715 remaining unsupported cases, no mismatches or errors,
and no changes to the sealed data or the default gate.
