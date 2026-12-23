# live mushroom spread

Native source: `src/world/random_ticks.calx` D321's `spread_mushroom`
and `can_spread_mushroom`; stock survival in `src/worldgen/survive.calx`.

Brown and red mushrooms take the original 1/25 draw, reject five matching
mushrooms within the density window, then walk five candidates with four
draws each, retaining each viable intermediate position without writing it.
Only a viable last position is committed with flags 2. The walk reads actual
ticket-owned blocks, raw brightness, the stock mycelium/podzol/nylium
override tag, and the upward CENTER support fact (not full collision face).
At most four held columns are looked up locally during the read-only walk;
there is no persistent cache or unmeasured speedup claim.

The physical Anvil regression covers a failed intermediate, vertical final
step on center-only fence support, cross-column write, same-species versus
opposite-species cap, bright/dark conditions, bright override, missed draw,
and unavailable density input. Neighbor survival checks use the same stock
center support, delegating actual removal to the existing drop owner.
Dynamic offset, open-lid and moving-piston support is refused rather than
guessed; plugin guards and complete drop parity are not claimed.
