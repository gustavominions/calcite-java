# Stock player rule-spared lava travel

The existing ordinary Survival player source now includes current-held
airborne plain stock lava where the actual `fire_damage` game rule is
disabled. This is not a general lava damage, immunity or movement
admission owner. Current verified registry tags identify lava's native
fire-rule branch (not a preceding drowning/fall tag). The actual
verified stock advancement catalogue has 12 `enter_block` criteria:
eleven name water and one end_gateway; no lava callback is omitted.
Unknown catalogues, true fire damage, unproved mixed/grounded or foreign
geometry, active effects, special gear, saved visual-only fire and lost
history remain outside this source. No changes to accepted input, client
checks, authorization or authority.

Native fluid base uses the actual entering lava depth, and player current
mean at the level's fast 0.007 or ordinary 0.0023333333333333335 scale.
Native `Living.travel_in_lava` uses 0.5 horizontal drag, vertical 0.8f
and `fluid_falling` when the depth is at most 0.4, or 0.5 all axes
when deeper, then a further gravity/4 downward. Use the actual held
collider and retain the native client-owned transient position/velocity
and movement counters before returning to first-good feet. No new
acceleration or STEP/SWIM is invented.

Base fire decrements only when positive, with the native visual fire
flag set at that point. The actual inside traversal checks the lava
fluid shape and above fluid, before the certified collector commits its
clear-freeze (already zero), 300-tick ignition and rule-spared LavaHurt.
That hurt is spared at native DamageRules before further hooks or a burn
sound/private random draw. A first lava ignition does not prematurely
set the visual flag: it becomes dirty on the next base. Food and the
empty effect owner's normal clock finish at the existing deferred cut.
The real protected branch does not change fall distance. Unsupported
turns continue through the previous fallback; actual positive hurt,
post-effect Fire Resistance guards and callback ownership are separate.

Native fixture `stock_player_lava_travel.calx`, pinned Calx 0a957126,
runs the actual fluids/current, `Living.travel`, real inside collector,
`DamageRules.spare`, native dirty fire data/packet serialization and
temporary-to-first-good position. Java uses the real held owner with
physically persisted terrain, the pinned rule/entry proof, actual
constructor cursor, temporary/snap views and physically cold files.
Both 120 complete rows are byte-identical, SHA-256:
`c0dad6bc970fab02114682b804a5724bde33ad86e026845f85f825ecc272a910`.

60 shallow, 60 deep, 60 fast and 60 ordinary level turns, 80 real current
impulses and 4 minimum pushes, 24 exact visual fire update packets,
232 temporary/snap views, 120 cold player files, no additional physical
terrain loads or UNKNOWN receipts, and four refusal controls. This is a
scoped ordinary rule-spared lava gameplay source, not full lava combat
or whole-server parity.
