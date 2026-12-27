# Stock embedded arrow lifetime and retained source

Pinned Calx `0a957126`, `src/world/arrow.calx`: `Arrow.loaded`,
`Arrow.saved`, `Arrow.tick_start`, `should_fall`; `ARROW_LIFE=1200`.
`src/world/entities.calx`: `remember_gone_source`,
`responsible_sources`, `GONE_SOURCE_TICKS=100`.

The real held Java entity-sidecar owner admits a narrow canonical ordinary
non-pickup arrow (pickup 0, no motion, ordinary arrow item, no potion/weapon,
no critical/pierce, no burning or portal/fall state) that has the saved
stone state and a proved full stone contact. The point may be inside the
block or within the native 0.06 contact cube at any of its six faces.
The complete 0.5 body and contact shell must contain only physically held
stone or air. Unavailable cells and other shapes are not substituted with
air. The owner preserves canonical NBT fields, allocates the world entity
ID/seed and native constructor UUID draws, and uses the saved UUID.
Its ticking turn decrements unsigned shake and increments life; the
1,200th life turn removes the row from both resident owner and physical
sidecar after flush. No stationary body RNG draw is introduced.
Withdrawal is not expiry; an admitted arrow no longer proven to remain
embedded does not run the bounded lifetime projection.

The existing dimension-owned attribution cut can now enumerate current
admitted arrow identities and recently expired identities (strict age <
100 game ticks) only for the caller's current online owner set. The
retained cache is runtime-only, disappears on cold world restart, and
does not authorize interaction or emit packets itself. The separate
[embedded-arrow tracker](JAVA-STOCK-EMBEDDED-ARROW-TRACKING.md) presents this
physical owner, but neither slice claims arrow-to-sculk
sensor/shrieker dispatch, first impact, falling, pickup, tipped/spectral
arrows, tridents, or a live client shot path.

`StockEmbeddedArrowSourceTest` uses real held stock terrain and physical
Anvil sidecar reopen: 67 admitted arrows on all six stone contact faces and
inside, 66 lifetime-1200 removals, unsigned shake 255→254, 67 unchanged
post-constructor RNG snapshots during the ordinary turn, 65 retained
owner identities at ages 0–99 but not 100, current roster filtering,
non-ticking and unloaded behavior, five untouched refused rows, two
cold reopens. This is a source-rule fixture, not native binary/session
parity.
