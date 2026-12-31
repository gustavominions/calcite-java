# current stock End dragon-fight saved data

Native `world/dragon_fight.calx` implements the saved End fight's
`DragonFight.load`, its exact default/partially readable fields, and
`peek_save/take_save` packing. The Java port previously had historical
metadata transformations for this file, but no current typed source.

`SavedWorldStart.stockEndDragonFightSnapshot` is a read-only existing
ordinary stock End owner. It uses the actual captured
`world_gen_settings.dat` current stock noise End seed and the fixed
current `dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat`
source, without creating either its directory or file. It retains the
original named envelope and exact physical bytes, including unknown
fields, separately from the native typed projection. The caller cannot
mutate the source bytes. Missing data gets the native new fight defaults;
present partial data retains the same codec diagnostics. Historical
source versions remain refused by this current read; no migration or
repair is attempted.

The detached typed state has the three flags, every native respawn stage,
respawn time, optional dragon UUID and exit portal, gateway list and
respawn crystal UUIDs. It uses the native numeric conversions and
result-or-partial order: optional dragon UUID/portal/gateways ignore
invalid values silently, the crystal list keeps a valid first-four
partial UUID with its corresponding error, and recognized prior rows
remain in input order. The pure packed projection preserves native
known-field order and omission rules; it is explicitly not an instruction
to rewrite the original source.

The detached gateway-order accessor models only the seed-specific
shuffle within native `DragonFight.init`: a nonempty saved list is
returned unchanged (including duplicate or unusual numeric values);
otherwise the exact native LegacyRandom shuffle of 0..19 uses the
configured saved world's own seed. No live encounter initialization,
boss bar, dragon/crystal admission, entity/ticket operations, gateway
placement, terrain mutation, RNG mutation or file write is introduced.
This does not close the broader world-specific seed revision #1828.

## actual native and physical proof

`tools/reference/stock_dragon_fight_saved_fixture.calx` creates
disposable actual native current saved files (or observes the absent
case), loads them through `SavedFiles.load` and `DragonFight.load`,
compares the detached native peek/take projection and writes a separate
native fixture projection through `SavedFiles.save`. The projection
cold Native read and exact data bytes agree. For gateway proof, it
invokes native `DragonFight.init` only on detached fixture data with
a fixed unused UUID and exports just the resulting order.

`StockEndDragonFightSavedDataTest` reconsumes the frozen native physical
inputs through the ordinary `SavedWorldStart` read owner:
- 16 native current/absent cases, including all five respawn stages;
  15 actual native-authored physical inputs (2,320 compressed bytes).
- 2,147 exact native packed data bytes and six exact ordered diagnostic
  rows, including lenient/partial numeric/list/UUID inputs.
- 16 cold Java reopenings, with prior source bytes, file identities,
  modification times, generator, unrelated clocks and unknown fields
  unchanged; an absent End directory remains absent.
- 69 independent signed/wide native gateway shuffles (including long
  seed extremes), plus the preserved loaded order or seed-selected
  order in every physical source case.
- An actual historical current-reader refusal leaves the file unchanged.
  No End region or new live entity owner is created.

The native fixture and its independent rerun produce identical TSV:
SHA-256 `1dcee4d6536ec13531913a853a3dfa932ae224e2c1ce586737f5b5b7652e9a2f`.
Actual native executable SHA-256:
`eeba7c25640e68b89ba07a0c8430f98f5945d28574e5da55248f088e4e50262a`.
The previous `SavedWorldStartTest` passes, and the existing native
End spike layout's 80 ordered rows remain exact. The optional full
generation portion of that older spike test was not run here.

## remaining autosave boundary

The separate healthy #1748 local saver now has bounded existing
metadata, ordinary terrain/entity/POI, map and ancillary owner cuts.
Native full `Saving.start_writers/Aside` still lets independent
all-file writes proceed while subsequent journal requests keep advancing.
The Java metadata checkpoint retains its owner monitor across physical
publication and conservative held-base receipts; releasing it safely
needs wider cross-family lease/receipt/dirty-generation ownership.
This detached End data codec makes no change to that boundary.
