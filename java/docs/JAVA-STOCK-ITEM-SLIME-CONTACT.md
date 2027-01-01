# ordinary loose item slime contact

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, actual
`Body.collide_move`/`restitute`/`emit_moved`, `Body.step_on_block`,
`ItemEntity.blocks_act_last` and the following drag/`Body.land`.
The former ordinary item owner omitted the native slime stepOn motion
scale and inferred a bounce by subtracting endpoints, requiring positive
descent with no planar motion. Real zero-distance and planar clipped
restitution already occurred in the collision body, but its source event
was lost. The actual collision now carries its positive/null slime
restitution with the exact returned Move identity, current origin,
requested vector and support effect. It is consumed only during the
actual admitted item turn and discarded at its completion. There is no
persistent collision or support cache.

For a currently held ordinary dry slime floor and neutral shell (air,
ordinary full inert stone-like obstacles), native stepOn multiplies X/Z
by `0.4 + abs(vy) * 0.2` iff `abs(vy) < 0.1`, after restitution and unit
speed, before nonliving ground/air drag. The separate rest path runs that
same hook but does not apply the moving turn's drag. A real previously
accepted descending movement may be replayed during rest only after
revalidating its unchanged current support and neutral swept path. BOUNCE
precedes HIT_GROUND, including contact at exactly the floor height; a
positive fall with no bounce still posts HIT_GROUND. The expanded new
contact has no unowned receiver or player audience, no dynamic shape,
no opaque nearby peer, no fluid/rain and no new held column. Current
legacy vertical bounce receiver handling is unchanged. The new cold
source validates only the otherwise ordinary existing item image and
actual same-held slime shell; no lid, piston, escape or other body
admission is widened. Native ItemEntity's own moved_acts does not emit
the shelf mushroom sound; no shelf mushroom source is introduced.

`stock_item_slime_contact_fixture.calx` calls actual native
`ItemEntity.loaded`, `Entities.tick_next`, `Body` and stock geometry.
Compiler `ff3db0faa92327a95489169732761d34c24ce9a7`. The fixture uses eight
ordinary routes: mixed weak/strong landings, zero-distance contacts,
stationary/tiny-motion rest, independent horizontal stone-wall collision,
zero-vertical/weak-threshold contact, and an unchanged stone control.
Four native entity IDs exercise rest cadence, both gravity flags and
warm/cold constructor lifetimes. 768 native turns (323 grounded),
94 ordered BOUNCE and 80 HIT_GROUND posts, no sounds. Reference TSV
SHA-256 `0f767fe72c313c80c6511a8cd4792759acf9637a1caf99f8c9ffbd6f7b948b14`.

`StockItemSlimeContactOwnerTest` compares all 768 actual physical Java
body rows, raw six motion/position axes, signed zero, fall, ground,
ordered posts/identity/support, age/pickup, body and level RNG. Thirty-two
actual cold resident reopenings, every physical Anvil save reread, no new
holders. Previous source diverges in the very first horizontal velocity.
Existing 16 physical bounce receiver/control cases (including dampened
posts), 80 rest/replay/changed-support rows and 12 physical rain/cache
turns pass. No all-item or whole server parity/performance claim.
