# stock literal map banner use

Native source: `server/network.calx` `map_on` and `world/maps.calx`
`toggle_banner`, `banner_at`, `same_banner`, `pack`,
`add_decoration` / `remove_decoration`.

The real existing `LiveBlockUseIngress` item-use dispatch now accepts a
strict selected main-hand ordinary filled map on a stock standing or wall
banner. It retains all existing PlayerBlockUse loading, reach, face/hit,
visibility, protection, border, mode, plugin, cooldown, inventory and
selection gates; it does not add an offhand route or alter any authorization.
The current same ordinary stock Overworld/Nether/End owner uses just the
clicked position in its current FULL holder, rechecking the exact observed
state. The sole banner name capability reads that FULL document's unique
current stock banner block entity, supporting absent and bounded literal
names. No new chunk/ticket/storage read, arbitrary lookup, level mutation,
guest marker or external recipient is introduced.

The admitted map is locked, tracking or nontracking, ordinary same realm, no saved
frames or guest/extra marks, no observed physical frame and no copied live
decoration provenance. Up to seven raw literal banner rows retain the
default 16-bin native HashMap order. A same-position same-dye/same-name
marker toggles off, whereas changed dye/name replaces the index and
preserves the live decoration's insertion position. A new key uses the
actual block's dye and name. The map geometry tests the block's center
(x+0.5, z+0.5) against inclusive ±63 pixels, and live marker positions use
that center. The cold native saved reader uses integer block anchors instead.
For the Nether live rotation uses the existing authoritative level game-time
receipt, native wrapping i32 arithmetic and no day/relative/client clock.
A missing receipt refuses the action; cold saved projection uses ordinary
180-degree rotation. An empty banner index is omitted. The existing map owner caps the total
shown decorations conservatively before insertion; the bounded source
rejects a new eighth unique banner rather than claiming general tracked
limit parity.

Only the exact source map before-image is eligible for the existing saved
map CAS/checkpoint/rescue lane. The replacement is recomputed and compared
before publishing; no block or selected stack is changed. Success increments
ITEM_USED once through the actual inventory owner. The live decoration
dirty state remains shared by the existing actual holders; the interaction
does not register or send to any new recipient. A later ordinary holder sees
the current state, not the previous initial packet. Existing dirty marker
cadence is unchanged.

Unadmitted in this locked-source slice: offhand, Adventure, unlocked map mutation (see the separate existing-raster-owner witness),
arbitrary richer/invalid names, frame/guest/named-target coexistence,
outside map/other realm, higher banner capacity, source/version mismatch,
and native success-stat behavior without existing map data. These are not
reported as implemented.

## physical evidence

`StockMapBannerUseOwnerTest`: four real independent Anvil worlds (End and
Nether, each tracking and nontracking), 25 FULL held columns and two existing
saved-player carriers per world, two standing banners and one wall banner.
Five actual UseItemOn ingress successes per world (insert/remove/reinsert,
same-key name replacement, new wall-banner marker), twenty ITEM_USED total, untouched held
map count and no terrain events. Exact live banner marker positions/order
and half-block-to-integer cold positions; original map bytes until the
checkpoint and byte-exact physical cold journal rescue. Negative actual
ingress controls cover protection, hidden column, offhand, reach, spectator,
Adventure, not loaded, wrong map realm, outside radius, unlocked/missing
map, absent map ID and non-banner. Pure bounds cover the native half-block
edge, empty removal, rich label refusal and bounded seven-key capacity.
Independent unchanged FULL demand and no new terrain acquisition. Actual Nether game-time values 12345
and 21474836480 exercise the ordinary and wrapping i32 rotations, while
missing clock authority refuses the use and increments no statistics.

This is a narrow stock interaction witness, not all map item-use or
official-client parity.
