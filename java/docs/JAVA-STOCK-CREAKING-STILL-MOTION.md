# canonical saved creaking NoAI motion retention on dry neutral terrain

Native references: Calx `0a957126`, CAL-412 / #1741 prerequisite;
`world/mob.calx::tick_thinking_after_fox`, `tick_rest`, `stepped_on`,
`inside_walk`, `base_tick_rest`; `world/living.calx::ai_start_as`,
`ai_rest_with`, `step_on_block_fast`, `check_fall_dy`; and
`world/body.calx::finish_moves` and saved Motion decoding.

The existing isolated physical creaking owner only accepted exact zero
Motion and `OnGround=false`. A headless canonical saved empty-Brain
NoAI body is still server simulated: `ai_start_as` snaps each f64
absolute motion component strictly below `.003` to positive zero;
`tick_rest` disables travel, not that snap. There is no client `.98`
decay, gravity, friction or displacement on the NoAI branch. The
remaining components (including exact ±.003) stay unchanged. The
same residual state persists through an ordinary non-tearing orphan
death tick before the terminal removal. This is not a generic live
motion or rider owner.

An already-grounded NoAI body still calls native stepOn and
inside_walk. The current physical owner now admits the same
complete held neutral, flat stock floor witness used for ordinary
resident movement, with exact feet height, empty body volume and
zero accumulated fall. Stone, dirt, non-snowy grass block and bedrock
have no stepOn or inside effects in this scope. No new terrain
requests, motion, support substitution, sound audience, or damage
claim follows. The existing headless, matching held heart,
constructor/Brain and ambient stream, body shell/peer, stable edit,
sidecar digest and opaque-root checks are retained. The admitted
delta magnitude is bounded by one; signed-zero/noncanonical inputs,
load-time motion rewrite, unknown supports, positive fall, slime or
other step effects, arbitrary Brain and actual living AI remain out.
Restored-heart dying, protected targeting and #1741 tear-down/TNT
source attribution are still not implemented by this owner.

`StockCreakingStillMotionTest` uses actual held saved region floor
rows and heart block-entity UUIDs, physical entity Anvil, actual
resident owner turns, and physical unload/re-admission. It compares
source-derived field-level native expectations and private body RNG
and level ambient draws at every turn. 40 trajectories over five
terrain types, both NoGravity states, protected living and orphan
non-tearing deaths, and two signed/boundary delta vectors give 800
actual turns, 40 Anvil cold reopens and 20 terminal physical removals.
Six unsupported controls (oversized delta, raw negative zero, off
support, missing support, a hole and magma) make no partial mutation
or RNG draw. The previous protected idle owner fails its first
physical snap, leaving `nextDown(.003)` instead of `+0.0`. Candidate
passes; these are source-derived local Java validations, not new
native executable receipts or a claim of complete #1741.
