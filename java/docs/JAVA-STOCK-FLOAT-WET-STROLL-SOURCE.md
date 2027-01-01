# Ordinary Float/Stroll: failed wet destination search

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`Mob.stroll_position/random_place`, `LandRandomPos` and
`DefaultRandomPos`, with the actual existing full/partial goal selector,
`Entities.tick_next` and `ChunkReads`.

The priority-zero Float goal owns JUMP, not MOVE. A water-avoiding
Stroll goal can therefore try its usual random destination while Float
is active. When both searches fail, it remains stopped: no path, no
steering, no extra goal state. In water there is no dry-branch
probability draw. The source tries exactly ten (15,7) land places then,
if all fail, ten (10,7) default places. Each place consumes x/y/z draws
in order, interleaved with the source support/placement reads. The
ordinary no-home admitted body has no additional direction draws.

Java now retains that precise negative selector receipt inside the
already admitted ordinary cow, brown mooshroom and pig still-water
owner. Allowed terrain evidence is only present FULL ordinary stone,
source water and air. Land selection requires solid-render support,
climbs stone and refuses a dry or unproved result. The default raw
BLOCKED/WATER path types carry ordinary nonzero malus; any optional
path-cache probe follows the indispensable same-column support read
and cannot reorder the four FULL slots. All twenty failed choices,
the body/current/movement shell and source read plan must qualify
before the body stream is published. A dry possible destination,
unknown or missing holder, other terrain type, positive path or
unsupported body/peer/audience must still refuse. No positive
navigation, dynamic flowing-water, collision/exit, authority,
game-rule, entity admission or constructor change is included.

The native fixture is `java/tools/reference/stock_float_wet_stroll_fixture.calx`.
It calls actual land/default probes on the pre-selector stream as a
separate diagnostic and actual `Entities.tick_next` for body, sound,
goal, path and ordered four-slot/pending-cache state. It uses the real
source `Mob.loaded`, `Seeds.take`, `Entities.saved` cold reconstruction,
`ChunkReads`, and the defined 3x3 held terrain, not synthetic selector
results. Full source signatures:

- entities: 4dd82f942b64e4b3f8699b4f7b80ab0de3045f9ecd34eeecfe9c71a16df994dd
- mob: 0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef
- goals: 76daba77405a97a3520c32d9f6e2b0b72eda4bfc1c0155325d58aa4b2e546440
- paths: dbae887eca4e161ca8758375adf2d9cb7cf94290178ca77e3202afa6c63b26e2
- body: c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2
- living: 711d7867c02c98924916701298ce252a44eaf255e5c747164d1ff368a049bdd2
- chunk_reads: f48bdf86bd44a3a8ce156f6665c03c99effa11cdbb8dd0288163996a90ee6acb

From the pinned native checkout, copy the fixture to
`src/test/stock_float_wet_stroll_fixture.calx` and build with the
pinned nightly `0.1.0-nightly.202612241209`, LLVM 23.1.5:

```sh
calx build --release --cpu x86-64-v3 src/test/stock_float_wet_stroll_fixture.calx -o /tmp/wet-stroll
for kind in 0 1 2; do
    /tmp/wet-stroll "$kind" 1 13 4 8 0 true
    /tmp/wet-stroll "$kind" 1 13 4 8 1 false
    /tmp/wet-stroll "$kind" 1 13 0 8 1 true
    /tmp/wet-stroll "$kind" 1 13 0 58 0 true
    /tmp/wet-stroll "$kind" 1 13 12 48 0 true
    /tmp/wet-stroll "$kind" 1 13 0 8 1 false
    /tmp/wet-stroll "$kind" 1 13 0 1 0 true dry
done > stock-float-wet-stroll-source.tsv
```

Reference SHA-256:
`12e208a594baedea70871ffaa072f338c1b0f77335f39257760aadbbe4018ea9`.

`StockFloatWetStrollOwnerTest` with assertions enabled used actual
normal stock residents, nine physical FULL Anvil columns, per-turn
entity Anvil writes and real cold reopen. It passed 21 native/physical
routes, 414 exact accepted turns, 24 actual both-failed Stroll requests
(480 native choices), 9 cold resets, 18 Float-running turns, 3 actual
native positive dry destinations still refused, and 1 absent-holder
negative control. Body position/motion/rotation/fall/air, private RNG,
ambient and look lifetime, sounds, four held FULL slots and ordered
pending UNKNOWN receipts are compared. The UNKNOWN receipts on the
accepted routes refer to already-held native cache misses, not newly
acquired holders: positive-destination and unheld refusal publish no
speculative destination requests. Physical terrain is unchanged after
its initial holder preparation. Only the existing no-path wet source
lane is closed; this is not complete #1785, whole-server or client
parity.

The previous `stock-float-goal-source.tsv` row `refused:13:true`
was the extracted chance prefix, not a positive native destination.
Its old unconditional refusal assertion is replaced by the stricter
actual positive-destination and all-failed source cases above. The
other four old refusal cases remain. The old generated-world test
could not complete in the isolated overlay: both its unmodified
baseline and candidate failed before any body tick in
`SavedWorldStart.open` with `world is not initialized`. It is not
counted as a passed suite.
