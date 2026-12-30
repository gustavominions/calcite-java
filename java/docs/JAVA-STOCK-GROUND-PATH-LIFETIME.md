# stock ground animal path lifetime

Pinned Calx 0a957126, #1785, world.navigation::move_to_entity,
move_along, tick, follow, toward_next, stuck_check and stop.

The actual ordinary adult cow/mooshroom temptation request can now
retain the complete native neutral walking path from its first admitted
constructor turn. An unfinished path toward the same resolved block
is reused. A new search preserves the native same-node comparison,
numbering and timeout reset, rather than silently replacing its cursor.
The start node is real: the native navigation tick advances at most
once per server turn, including the reduced selector turns.
Waypoint tolerance is the source f32 per-axis width rule with the
native vertical test, and direction-based corner cuts use the actual
observed feet and the next two nodes. The 100-tick stuck test, the
separate world-time node timeout, retained speed/modifier, stop and
new-path restart preserve the source clocks.

The follower supplies the actual current native node to the existing
resident movement owner. The general Java MoveControl, physical travel,
movement emission and collision owners are *not* replaced or claimed
exact here. The native logical stock cow/mooshroom speed register
(0.2 base, 1.25 temptation modifier) is used for the native watchdog and
timeout, not presented as a measured native physical trajectory.

The path's actual bounded native search region is fenced by its
currently published FULL residency/weak body identity and owner-local
block version. Neither a holder nor an old chunk body is retained.
Any geometry edit, holder turnover, unsupported next ground cell,
foreign body motion or unsupported goal/body context retires the
exact lifetime; it never restarts guessed past clocks. Dynamic native
recomputation/changed-block dispatch is still separate. No new
tickets, player, mob, network, plugin or path authority is introduced.

The executable java/tools/reference/stock_ground_follow_fixture.calx
runs actual native Navigation.move_to_entity and Navigation.tick
over the independent physical observations in the fixture. It
includes 107 actual stock cow temptation turns over held flat stone
and a real three-block-high wall detour, with reduced-turn advance,
retarget, stop within 2.5 and restart. Another 124 observations read
real retained physical entity slots to exercise the 100-tick
watchdog and long game-time node timeout separately from locomotion.
All native and Java rows match: 231 rows, SHA-256
dd1a769a11fe6cff732ca2d677b833b8a4492f4f5a563055bdf3e0f5c08a8c36.
The physical fixture compares actual remaining nodes, current wanted
node, next index, path number/id, target, done/stuck, countdown,
f32 waypoint and logical speed, then cold-reopens the saved body with
no invented transient path. An actual cobweb edit and a neutral
off-path edit both retire the receipt without ticket demand or
restarting after restoration.

Prior Java physical baseline has identical pre-turn body coordinates
through turn 16 of the straight route, then incorrectly keeps
(11,64,8) on the reduced selector pass; native selects (12,64,8).
The preceding source-backed path creation and ordinary temptation,
parent, ground-navigation and growth suites remain green.
