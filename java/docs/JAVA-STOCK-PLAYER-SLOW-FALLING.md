# Stock player Slow Falling clear-air travel

The already admitted ordinary Survival player body now carries the pinned
passive Slow Falling effect through a certified clear-air held source. This
includes an actual first loaded stock body with a saved passive effect
and subsequent continuously witnessed ordinary dry airborne turns. Current
full air, known dry source and private cursor, ordinary profile, empty stock
inventory, held geometry and current effect chain are required. No new
movement input, packet/peer admission, authorization, movement checking,
effect source, grounded collision, or fluid branch. Levitation remains
outside this owner: its native start/advancement state and existing client
floating-check coupling are distinct.

Native base fluids/air precede `player_tick_effects`. Its retained effect
after countdown (including hidden promotion) decides whether `aiStep`
resets the fall and `Living.travel_in_air` uses effective gravity. The
actual entering fall is reset before the body return; a real fall origin
with an external advancement listener is explicitly refused, rather than
skipping that trigger or adding a new callback. A sole passive effect has
no modifier or action. Its existing effect owner counts down exactly once,
and the actual post-countdown receipt must agree with the preflight copy.
The native `Body.effective_gravity` is min(gravity, 0.01) only for
falling/still velocity after the unchanged clear-air move, ordinary 0.08
while rising. Apply the original float drag afterward. The player profile
and client movement acceptance remain unchanged.

The real held dry base fluid peek remains continuously owned on supported
turns following expiry, instead of restarting the old dry shortcut and
generating an unnecessary UNKNOWN. The previous ordinary dry path is still
available where the continuation is not certified. No terrain authority
is added.

Native fixture `stock_player_slow_falling.calx` uses pinned Calx 0a957126:
actual PlayerEffects read/add/act/end, passive notification bytes, native
body travel/inside, and the same base clear-air fluid and read source. Java
uses the actual held player runtime entry, physical Anvil source, private
cursor, and body/temporary view/snap. The two initial saved-effect anchors
are loaded from physical player files; all 98 comparison rows are then
cold-saved and re-read. Complete native/Java row SHA-256:
`39741b1d3abb7d377e600408edf90cb23e8c5425d050b8227aa99c5e6b7d846a`.

12 positive fall resets, 20 rising and 52 falling/still active turns,
14 expiries, 12 hidden/periodic update packets, 14 removal packets,
216 temporary/snap views including the separate dry anchors; zero
redundant UNKNOWN on the complete source rows (12 previously issued on
post-expiry turns). Physical terrain unchanged. Active fall-observer and
mixed-effect refusal controls remain. This is scoped ordinary dry
slow-falling gameplay, not all body effects or whole-server parity.
