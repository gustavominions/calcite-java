# native stock ruined portal geometry and scattered structure owners

The native ruined-portal `template_piece` reconstructs its bounding
box from the verified template's size, rotation, mirror, pivot and
position before it decides which region owns the full placement. After
placement it stores this canonical box on the structure piece; spread,
drip columns and vegetation use the same new box. Java previously used
the retained saved box both for the center gate and the postprocessing
geometry and did not return a changed piece to the start owner. A
retained stale box could therefore skip its actual placement or assign
it to the wrong region.

The existing detached stock ruined-portal placer now reconstructs
that native box, refuses an incorrect center without a write or a
random draw and retains the corrected box through the existing
`StockStructurePlacement` / `StructureStarts.replacePiece` path.
The current saved-reference intersection checks are unchanged. There
is no new live placement, entity, provider or admission path. The
actual native processors, weathering, ordered block-entity and RNG
ownership remain in place; this change does not alter template palette
ordering.

## native and physical evidence

The two test programs use the authenticated official 26.4.1 bundle,
native Calx registry facts and actual native procedural/template
owners from `0a957126`. The test terrain is a bounded retained
nine-column region, not a claim of full world seed generation.

- `native_stock_ruined_portal_owner.calx`: all 13 actual stock portal
  templates, four rotations, the ordinary/front-back mirror, all six
  native vertical placements, cold, air pocket, overgrown, vines and
  blackstone cases. For each template both canonical and stale saved
  bounding boxes are tested. All 26 placements / 234 columns (5,750,784
  state words), 26 ordered chest BEs, ticks, marks, saved piece NBT and
  both random continuations are equal. Native raw witness SHA-256
  `a0dfa7e04af21d59aa78bf78a4c08f01ab3e8c99a6b3477934f1e62a193dff78`;
  canonical semantic transcript 23,065,816 bytes, SHA-256
  `864eab9feea62d57a8521f0ad527525b60214e2df5811a6d26f1e6cd2c0ed8dc`.
  The pre-fix Java owner fails the first stale portal's saved box;
  actual Java `FreshStockLighting.finishStorage` and Anvil cold
  reopening preserve the native piece and state data in 26 FULL
  outputs. The old-center control also leaves the untouched region
  and both RNG streams unchanged.
- `native_stock_scattered_owner.calx`: independently verifies the
  existing full jungle-temple and desert-pyramid placement including
  native desert archaeology `afterPlace`, new height and chest
  flags, the same piece retained across all intersecting chunks, and
  all four orientations at two signed start coordinates. The existing
  Java scattered owners are already exact in this cohort: 40
  placements, 983,040 central state words, 120 saved BEs (56
  brushables), ticks, marks, native loot data and seed continuations
  match. Native raw witness SHA-256
  `84bf648fd78471679bee11c6353203f33f4dfafa3f8099671fc797ad9fbcb547`;
  canonical transcript 3,960,624 bytes, SHA-256
  `9926a5247a6afa20b7e79575070b8e50a00ab1dd6332115d4f52433ef5c2f215`.
  All 40 FULL outputs also reopen exactly.

Each test compares the actual native semantic transcript with optional
raw native input, or the pinned canonical hash when run without an
argument. The complete retained physical FULL data is written using
the existing owner, closed and reopened, every block and saved piece
and BE checked against the validated in-memory output. Physical raw
bytes are checked for equality across their own cold write/read,
rather than treated as a cross-JVM raw map serialization guarantee
(compound member order can vary between JVMs).
No independent native file-layout or live client claim is made.
Reproduce the Java tests with the existing feature-facts and
authenticated bundle environment variables, and the native programs
from the native checkout containing its pinned
`oracle/jars/server-26.4.1.jar`.
