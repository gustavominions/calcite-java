# retained native normal and badlands mineshafts

Native saved-start order and canonical loading retain the old
normal or badlands shaft, with room, corridor, crossing and
stairs pieces. The world seed used for today's prediction does
not necessarily reconstruct old generation. Both official
mineshaft definitions have NONE terrain adaptation, but their
start/reference metadata remains positive.

The terminal retained stock structure receipt now accepts the
complete actual saved shaft graph for both stock definitions.
It validates the authenticated unoverridden definition and
matching MST type, canonical bounded piece box/orientation,
generation depth, first anchored room, room-entry strips,
corridor length and native rail/spider/placed-spider flags,
crossing height and direction, and stairs dimensions. The native
saved-piece loader must round-trip the *entire* start exactly:
invalid, unknown, mixed or rewritten records are not receipts.
Native on-disk placement flags are retained, not rerolled.

This is only the existing physical already-decorated/LIGHT
owner, including the complete 17x17 start cut and exact reference
map. It does not request fresh terrain, piece placement, carving,
spawner/minecart publication or the original mob generation step.
The positive density and old-jigsaw-only active preterrain/TERRAIN
gate is unchanged. No new block entity, live/gameplay, provider,
custom or selected-pack admission is granted.

## actual native stock geometry and physical retained source

`native_retained_stock_mineshafts.calx` calls Calx `0a957126`
stock `create_structures` with the actual verified 26.4.1 jar,
its real noise settings and eligible fixed biome, then native
`reloaded_start`, `load_start`, `create_references` and
`beardifier_for`. Both stock variants preserve all four piece kinds,
native piece order, room openings, exact saved bounds, the positive
reference counters and reference keys; all four have no beardifier.

| stock start | pieces | FULL bytes | packet bytes |
| --- | ---: | ---: | ---: |
| normal 6,-8 | 59 | 31,576 | 21,626 |
| normal -6,8 | 137 | 33,838 | 15,472 |
| badlands -1,-12 | 109 | 41,536 | 25,748 |
| badlands 5,-14 | 156 | 38,572 | 17,529 |

The independent raw native transcript has SHA-256
`a83d5e178ef70f1a3af2556d8354ba5a099185c52348a6a11446f4fdc8b1d61f`.
The complete canonical transcript of **461 pieces** is 52,184 bytes,
SHA-256 `41b94a75100b19683d208e3f00e9e274a573c12dbf1148020cebc6ebd4712e60`.

The real Java stock generator supplies an independent settled
old base, carrying those native start and reference maps.
Under a changed current seed, marked and marker-free LIGHT and
INITIALIZE_LIGHT physical MCA records advance through the actual
retained owner, preserving all 16 expected FULL bodies, and their
packets after cold reopening. All 288 neighboring physical slots
per case remain unchanged (1,152 across four worlds). Refusal
controls cover an altered root box, piece type, reference-counter
type, shaft variant, malformed room opening, wrong reference,
unbound loader, selected-pack structure replacement and active
terrain proof. The raw native transcript covers genuine fresh
start geometry followed by native saved loading, not an
independent native file-layout witness or an already-placed
spawner-containing body.

Run `RetainedStockMineshaftTest` with the existing verified bundle,
surface/carver/features/structure asset variables. An optional
raw native transcript is compared directly; without it the
canonical digest above is pinned. The native witness uses the
checkout's `oracle/jars/server-26.4.1.jar`.
