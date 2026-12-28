# Trusted local stock relative displacement

Native #1802/CAL-3224:
`src/plugin/host.calx::move_by,travel` at source 0a957126
(blob 9950f16d9c0d4aef054a23ae36b3dfc8fd6470ad),
`src/server/network.calx::moved_by,plugin_teleport,perform_teleport,teleport_by`
(75f902774fe8514ce956b6458e89014708541775),
`src/test/play.calx::move_by_session`
(f00a4d2d8e69150c022f93e2aecef873ce5b38c5), and the ABI1.24
`player_move_by` declaration (80be3f4fa4d482f0f7ab9759c5007c547c7382f1).

The ordinary nonrecorded stock owner now has a strictly bounded,
opt-in trusted local Java AfterTick route. It revalidates the current
already admitted peer UUID, entity, stock dimension, and placement
receipt. It runs before the existing tracker publication. Only ordinary
loaded alive standing on-foot ground players, at scale 1, with no
gliding/flying/impulse/levitation/spinning, active item use, pending
teleport, mining/ack, open menu or cursor/crafting transient qualify.
Both poses must be inside their one existing sent FULL column,
on a neutral complete stone floor with empty body cells, inside the
existing border; another live peer may not occupy the destination.
The bounded subset is horizontal only, with known vertical movement
zero. It neither generates, reads an unheld column, allocates a ticket,
changes realm nor admits a command or guest capability.

As native moved_by and perform_teleport do, the current absolute
position is first added to the requested distance, then recomputed
minus the current position for the packet. This preserves f64 rounding
rather than substituting the originally requested raw double. The
existing actual movement controller's relative teleport uses **all
511 flags**, zero wire motion/angles, the current client's known
movement, and the existing pitch/yaw rotation order. It settles server
vertical movement by multiplication with zero and keeps the on-ground
state, as the non-gliding native teleport does; the actual existing
teleport callback handles fall reset. The already current Play latest
snapshot and same-column player location are updated before the
existing transport emits the correction. There is no realm or view
graph movement, and the normal absolute acknowledgement path remains
responsible for accepting the correction.

StockLocalRelativeMoveTcpTest: two actual encrypted local synthetic
clients through the production stock factory. Alex first walks with a
nonzero known horizontal velocity. Six disallowed proposals (outside
column, vertical, solid target, another peer, NaN, no displacement)
leave the owner and wire unchanged. One admitted proposal emits the
complete source-derived relative position packet bytes, all 511 bits,
native f64 difference, zero wire deltas and angles, correct allocated
teleport ID, existing heading, retained known horizontal motion and
server ground settle. A second pre-ACK request is refused, the real
absolute ACK clears the pending position, both players save cleanly;
Alex's cold position/rotation and Steve's unchanged cold pose are
exact. No new view/ticket or realm change, or private position packet
to Steve. AuthoritativeMovementTest, PlayMotionBindingTest,
PeerMovementFanoutTest and LiveMovementFirstContactTest also pass.

This is partial evidence, not guest API1.24, native permissions,
teleport-event/guard redirection, asynchronous handoff, other worlds,
riders/sleepers/gliding/active mining/item behavior, replay, or general
vertical/far move parity. Trusted local host selection is not new guest
authority or a waiver of existing authentication. No native full server,
official client or performance claim.
