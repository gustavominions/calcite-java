# native passive stock template finalization

Previously cow, sheep, horse, camel and allay anchors in official
stock jigsaw templates fell through the generic position-seeded
`StockStructureMobs.finish` approximation. They are already admitted
stock saved-entity types, but the fallback did not execute
`WorldgenMobs.placed` / `Mob.finalize_spawn` using the region's shared
random. In the first native fixture the previous Java owner's next
region RNG word was 910720432 instead of native 849991206.

The existing detached saved-template owner now covers all the
verified ordinary passive stock anchors in this family. It loads
the saved attributes and existing permanent follow-range bonus,
retains the seeded UUID and shared-region RNG ownership, and
finalizes in native order:

- cow: climate variant then sound, retaining saved living fields;
- sheep: climate-specific color distribution and the rare pink draw;
- horse: coat and marking, randomized max health, speed and jump
  strength in the native draw/math order, with health loaded before
  final attribute changes;
- camel: the fresh-generation full-stand pose tick, tame and equine
  fields at the existing zero-time detached generation profile;
- allay: its empty inventory, ordered default vibration listener and
  duplication cooldown, with ordinary mob attributes and left-handed
  draw.

A loaded permanent follow-range bonus is preserved without drawing
its replacement, as native does. Other ordinary common save fields
use the shared existing serialization path, and the allay listener
uses deterministic native compound key order. This does not add a
new entity type to the live resident scheduler, change admission,
grant permissions or implement arbitrary/custom entity loading.
Nonempty/malformed brains, owners, listeners, inventories and
equipment remain outside this new exact lane.

`java/tools/native_stock_passive_templates.calx` loads the official
26.4.1 bundle and actual registries, including native
`mob_facts_of`, then runs `place_in_world` with the ten actual stock
templates' 16 entity anchors and blocks omitted to isolate the
native entity finalization owner. `StockPassiveTemplateMobsTest`
uses the full existing Java `StructureTemplatePlacement` jigsaw
caller with these templates (including their block placements),
three actual climate biomes (plains, desert, snowy_plains), three
world seeds and four rotations, with one sequential shared region
random and native seeding ledger per case. All 36 cases, 576 saved
entities, subsequent RNG words and 324 ordered entity lists are
byte-identical to native; all 555,420 bytes:

`9f8b91eda642900806e7a3426aaac2e6ad6f67f6b0822f8ad7b910c0ce1d8778`

Each generated sidecar is validated through the existing destination
owner, written to a private temporary MCA, closed and reopened, with
all saved tags and raw bytes unchanged. 36 physical sidecars (552,936
bytes including length prefixes), deterministic across fresh JVMs:

`c5e081127ac41893e3ec0d0af0be424cc8f07a88a199dedc43dd42cfc9dd3f90`

The sidecar file proof is a Java physical round trip, not an assertion
of independent native file bytes. Native entity-list NBT itself is
byte-exact. The test checks 30 additional out-of-lane shapes against
the new exact helper, with no entity or region RNG draw on refusal.
Existing stock processor, stock template, full membership, dispenser,
sculk, trial chamber and camp tests pass. No timing or live activity
claim is made.

Reproduce with CALCITE_TEST_JIGSAW_BUNDLE and
CALCITE_TEST_FEATURE_FACTS from the authenticated local bundle. The
test can accept the raw native transcript as its single argument or
check the pinned transcript hash independently. Native source is
Calx `0a957126`; run the compiled witness from the native checkout
with its existing pinned `oracle/jars/server-26.4.1.jar`.
