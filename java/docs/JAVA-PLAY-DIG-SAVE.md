# Bounded Play digging and explicit saved-world update

An admitted local Play session can opt into `PlayDigIngress`. It hands the
four digging actions to `PlayerDigging` through the existing protocol-779
`PlayDiggingBinding`. The coordinator calls its network acknowledgement phase
before processing that tick's input, then advances the game-mode digging
state. Other actions sharing the same packet (dropping, swapping, use-item
and stabbing) are outside this route. No default listener enables it.

The world owner must implement the ordinary block mutation, not the packet
decoder. `SavedLightingWorld.blockState` reads the same loaded state updated
by `replaceBlock`. Through the bounded effects sink a committed edit sends
its block update and then its light updates to the initiating client's
already-sent chunks; changes to untargeted chunks still belong in the
server's save. This path does not implement world-wide tracking or assert
full upstream block/light scheduling order. Output is owner-confined and
uses the existing egress limits.

The fixture handoff separates preparing a detached `SavedWorldWritePlan` on
the owner from writing it on a separate worker with explicit exclusive region
handles. Breaking a block and preparing its plan leave the old region bytes
unchanged until that explicit commit. It does not install automatic writes,
operate on user saves, or add a transaction guarantee beyond writeback's
existing preflight rules.

`calcite.runtime.LoopbackPlayTranscriptTest` now drives a real creative
dig from an encrypted, compressed local TCP peer with fixture identity
authority. It proves an out-of-reach action is acknowledged without mutation,
a reachable glowstone breaks, the initiating client receives the center
block/light and next-tick sequence acknowledgement but not the light for
unseen neighbors, and the west region's underlying light is nevertheless
updated. The simulated world is a temporary pre-existing 3×3 FULL, lit Anvil
cohort seeded from pinned vanilla block states. A fresh read after explicit
writeback proves the source is air, neighboring block light falls from 14
to 0, the floor and an unfamiliar saved tag are intact, and reopened center
light yields the exact published wire packet. The route does not verify
drop creation, tool wear, block entity destruction, unrelated right-click
actions, general unbounded worlds, or production authentication. Native
dig codecs and cross-region persistence each have separate reference tests.
