# Settlement of projected block-break rewards

The original `network.break_edits` applies only committed changes. It
clamps negative XP to zero, never adds XP suppressed by the drops rule,
and can still replace XP already queued with drops off. An unchanged
drop list keeps the original entities, including their planned offsets
and velocities. The optional receipt distinguishes no change from
explicit zero XP or clearing a nonempty spill. A cancelled break does
not reach reward application.

The detached Java settlement covers the existing event-14 rehearsal's
simple stack lane: no write, identical write-back, or an empty list.
Adding or replacing arbitrary item stacks is outside this lane. It
does not perform a break, draw loot, spawn rewards, write world state,
or decide which prepared gameplay owner may apply the proposed edit.

The fixture runs the pinned `break_edits` method body verbatim inside a
standalone shim with the original `Tag.java_equals`. The shim supplies
only the fixture's drops rule, projected rewards and settled touched
fields. It checks the caller's cancellation gate separately.

Copy `block_break_rewards_reference.calx` into `src/` of a disposable
checkout at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Use Calx
`34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/block_break_rewards_reference.calx -o /tmp/block-break-rewards
/tmp/block-break-rewards > block-break-rewards-native.tsv
```
