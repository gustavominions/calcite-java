# Loaded stock functions and schedule names (#1808)

## Native source and actual Java owner

At 0a957126, `src/server/network.calx::custom_suggestions` (CAL-165)
uses the current function library's registered entries and built tags,
with `suggest_resources_after(tags, "#")` before ordinary resource
completion. The schedule clear provider iterates the waiting names of
`world.scheduled`, retaining only names accepted by Identifier.parse.
In particular a scheduled tag's literal `#` key is not offered on
schedule clear. The native builder skips the exact typed text, uses
case-folded namespace/path segments, sorts and caps at 1000 without
plugin contributors.

`StockFunctionSuggestions` binds this projection to the existing
`OnlineServer` callback: the current selected immutable
`ServerFunctions` catalog and current world-owned
`SavedScheduledFunctions` timer queue. The supported root
`function`, `schedule function`, and `schedule clear` paths and
already-supported execute redirects are selected by the actual
completion cursor, not a substring-only parser. No command tree,
permissions, execution dispatcher, packet type or plugin hook changed.
Requests unrelated to these routes do not acquire the catalog/queue.
No pack or disk reads occur in the completion provider.

Function/tag availability is scoped to this existing Java catalog:
malformed function syntax is omitted by its parser, and required
unresolved tag members omit their tag. A bounded validity projection
of the existing RegistryTags.resolve walks definitions without
constructing the flattened member vectors. It handles optional
misses and cycles as that resolver, at depth <128 and at most one
million definition/entry visits; deeper or budget-unadmitted trees
are deliberately not offered. The sorted immutable result is reused
per catalog. Current ordinary names are still offered. Native full
command-function syntax/registry validation, generic plugin-assisted
and debug function execution, native execute-if-function, archive
reload sequencing, and unbounded native tag registry behavior
remain outside this slice.

## Verification

- Source-derived native matching/range fixtures: 46 projected rows at
  three permission levels, 138 exact clientbound response headers,
  strings, no-tooltip bits, UTF-16 ranges including an earlier Unicode
  argument, plus cap, lazy-owner and unsupported-path controls.
  The native builder/source rules were transcribed; this is not an
  independently rerun native compiler witness.
- Both 1003-name catalog and waiting snapshots retain exactly the
  first 1000 sorted matching names. Optional cycle and required miss
  controls plus a 140-level inactive tag chain keep the actual
  ordinary names and reject the unbounded prefix.
- Real SavedWorldStart selected world-pack fixture loads valid
  ordinary functions, a macro, valid group and empty tags, and
  excludes bad function syntax and required missing tags. Selecting
  the offered group invokes the two actual storage mutations;
  selecting the macro with storage invokes the actual compound
  argument owner. A later pack file is absent from the active
  catalog and available on cold reload. Three actual schedule writes
  (two functions and a tag), one selected ordinary clear, two due
  callbacks and two physical cold reopens preserve the exact command
  storage image and timer state, with no catalog-induced queue writes.

This remains a partial #1808 behavior, not an assertion that all
native argument completion or function execution is ported.
