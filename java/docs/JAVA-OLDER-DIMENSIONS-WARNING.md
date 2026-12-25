# Older split dimension startup warning

Source port of [Calcite #1835 (CAL-3246)](https://github.com/ellipog/calcite/pull/1835),
merge `072e68d3bd9abef62a4b05af9dde6e480e3e51e6`, in original
main `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`. Java base
`05356a51`. The source detector is
`src/storage/older_dimensions.calx`, called during cold world open
in `src/calcite.calx`, with tests in `src/test/older_dimensions.calx`.

Older Paper/Spigot (before 26.1) used separate sibling folders for
the Nether and End. The Java port now reports the unused location
and the current world's destination during stock cold startup
after its exclusive metadata open and before generation. Each
dimension is independent: a regular Anvil file in
`<world>_nether/DIM-1/region` or `<world>_the_end/DIM1/region`
triggers the warning only when the corresponding
`<world>/dimensions/minecraft/{the_nether,the_end}/region` contains
no region files. This follows the actual world name, not just
`world`. Region filenames suffice; no region contents are read
or interpreted for discovery. As a conservative Java storage
boundary, linked and nonregular entries don't count and unreadable
optional paths are ignored; the original's name-only check is
broader. No files are moved, copied, created or replaced by the
detector. The existing same-world metadata/legacy-layout policy
remains unchanged. The advisory message tells the owner to stop,
back up and manually copy the three folders, converting older
storage if necessary. Console text follows this Java branch's
existing English log convention; the native seven-language
console infrastructure is not introduced by this change.

The call belongs to `PreparedCohortService.openWorld`'s actual
stock startup path; passive opens and private staged-world
initialization do not emit the warning. The Java port has no
native hot-restart world-adoption path to enable here.

## Verification

`OlderDimensionsStartupTest` checks absent/empty folders, independent
warnings, temporary/nonregular entries, custom world names, suppression
once each own dimension has region files, linked paths (where the
filesystem supports links), repeatable message paths and unchanged
physical tree contents/bytes. It also invokes the actual cold
storage-open helper with a valid local saved world, without starting
a listener or login session. Each cold open warns while the older
Nether remains unused; passive open does not warn; an actual
own Anvil region suppresses the warning. The older sibling bytes
stay exactly unchanged and no automatic copy appears.

Against the original Java startup code with only the standalone
detector available, the new test fails
`cold stock startup warning missing or inconsistent`; with the
actual startup hook it passes. `SavedWorldStartTest` and
`SavedWorldLockMarkerTest` also pass. An additional broad
`SavedDataMigrationTest` attempt fails with the same pre-existing
`HistoricalScoreboard$LoadFailure: duplicate historical scoreboard display slot`
at line 44 on both unmodified base and overlay, with verified
unchanged fixture hashes. That unrelated scoreboard migration
is not modified or claimed passing here.
