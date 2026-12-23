# live stock terrain spread

Native source: `src/world/random_ticks.calx` (D321, CAL-380),
`RandomTicks.spread`, `stays_alive_under` and NYLIUM.

Grass and mycelium decay on a full fluid or fully dampening/occluding cover,
except one snow layer. Surviving sources with sufficient raw sky-adjusted or
block light take the original four x/y/z draws in order, even where no target
is writable dirt, and spread with flags 3 when the new state survives with
no water above it. The stock snowy variant is selected from the pinned snow
tag. Crimson and warped nylium become netherrack where the shared occlusion
and dampening tables stop all light from above.

The physical live owner test checks snow, flowing and full water, dark
sources, the four exact draw schedules including repeats, cross-chunk
publication, and direction-specific slab occlusion. Missing columns are
not treated as dirt or invented support. Custom spreading block classes and
plugin guards are not claimed.
