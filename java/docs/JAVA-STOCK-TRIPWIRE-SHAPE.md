# Stock tripwire neighbor connections

Source: Calx `0a957126`, `src/worldgen/shapes.calx`, `SHAPE_TRIPWIRE`.
A horizontal change joins the notified side to any wire, or to a hook facing
back toward the wire; all other neighbors disconnect that side. Vertical
notifications leave the state alone. The live shape owner and stock structure
projection use the same rule. Attached, powered, disarmed, and the other
three sides are retained. An unknown neighbor is not treated as air.

`StockTripwireShapeOwnerTest` checks 128 wire states × 6 directions ×
146 registered neighbor examples (128 wires, 16 hooks, stone and air)
against the source rule. It also places and turns hooks and adds segment
pairs using actual held chunk edits, checking update flag 2, notification
order, absence of scheduled ticks, and a cold Anvil reopen. No external
assets are required for this fixture. These are not end-to-end native
server comparisons.

This covers neighbor geometry only, not hook-line tension and power,
pressure or shears, placement rules, or redstone signals.
