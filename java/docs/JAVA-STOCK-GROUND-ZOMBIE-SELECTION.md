# ordinary grounded zombie target selection

Pinned Calx `0a957126`, #1785. The exact grounded ordinary zombie
chase previously required exactly one player and disabled
`mobGriefing`. This owner now accepts multiple actual ordinary
standing players and the stock default rule where its earlier
RemoveBlockGoal search can be proved negative.

* On initial selection, native `Nearest(SEEK_PLAYER)` checks the
  existing team eligibility, feet-to-feet follow range, then
  squared distance from the mob's eyes to the candidate's feet,
  using the actual held sight ray. The selected candidate is the
  strict nearest visible player, not the first Java entry. Equal
  visible scores stay outside this exact lane: no assumed
  native `players_in_order` is introduced.
* The active target goal keeps its selected current player even
  when another nearer player is present. Its native unseen/range
  continuation clocks are full-selector-pass clocks, not a
  repeated initial nearest search. The previous path owner and
  its holder/version fences remain unchanged.
* Each known ordinary peer must agree across the current actual
  target, nearby and natural presence rosters, with the ordinary
  standing hitbox and eyes. Existing body-shell checks remain;
  the actual sweep must be disjoint from every such player's
  body. This does not add overlap, push, damage or other entity
  authority.
* Native `RemoveBlockGoal` is registered before the two LOOK
  goals and melee. When mobGriefing is true, its all-negative
  `Rings(24, 0, 3)` search consumes the failed
  `reduced_tick_delay(200 + next_int_below(200))` draw before
  those trials. The seven layers, 47x47 candidate rectangle and
  two above-cell tests are on current published FULL holders
  only. Uniform stock rows skip unnecessary scalar reads;
  mixed rows inspect literal candidate cells. A covered turtle
  egg is not removable. An absent/changed/unreadable holder or
  a genuinely removable egg does not establish an all-negative
  proof. No requests, edits or additional loads are issued.
  The established melee goal's MOVE priority prevents later
  RemoveBlock attempts, leaving its initial clock unchanged.

## native and physical gate

Native compiler `d41d6e119a66983359184bdde464281da7c4debb`,
release x86-64-v3. The source fixture uses native
`Mob.loaded`, `Entities.tick_next`, actual native player bounds
and stock collision/goal code. The 24 accepted trajectories
include three simultaneously current players, nearest first and
nearest second, a physically nearer occluded candidate, target
retention when another player becomes nearer, both entity-ID
selector parities, two distinct constructor stream seeds,
disabled and enabled mobGriefing, and actual covered eggs on
enabled routes. Those rule-enabled routes capture native
RemoveBlock next-start delays 172/192, retained while melee runs.
Four separate first-turn source rows have an actual removable
egg and report delay 10; though higher-priority melee overtakes
the initial goal, that positive search is not admitted by Java.

**672 accepted native body frames, 1,344 physical Java FULL/Anvil
frames** across both existing constructor reservation routes.
All actual target UUIDs, raw six body velocity/position values,
body/head/pitch angles, random seed, last-check/repath/attack/
arm/visibility clocks, RemoveBlock retry delay, complete remaining
path and navigator clocks, native sounds, actual terrain STEP
receipts and watched aggression metadata compare. Player
enrollment is deliberately reversed relative to the reference
roster, so a first-listed shortcut fails this proof. Forty-eight
resident roots cold reopen with the saved position/motion, no
invented saved goal clock, and the same held ticket demand. The
test adds physical equal-score refusal, actual source-positive
egg refusal, genuinely unavailable outer FULL holder and eight
nonselected overlapping player controls. It does not claim the
old fallback's unowned push outcome.

`stock-ground-zombie-selection-source.tsv` SHA-256:
`3eda1507db7aa9901a1ac59e13d3f0fdf906f2c47d36994c45e3e8dfa09d9a76`.

Reproduce: copy `java/tools/reference/stock_ground_zombie_selection_fixture.calx`
into the pinned native `src/test/` under its name; build release
x86-64-v3. Run each mode 0..5 with `mode id base 28` in
lexical file order (1/13, 1/45, 2/14, 2/46). Then run mode 6
with the same pairs and append only its first row. Mode 6 is not
an accepted route. `StockGroundZombieSelectionOwnerTest` replays
the accepted literal inputs through actual Java live resident and
Anvil owners and the existing player presence APIs.

Initial random selector failure, an active competing idle/LOOK
goal, positive egg-breaking behavior, unresolved equal scores,
nonordinary postures/profiles, resident targets, overlap/push,
unowned path terrain, broad source scheduling and full #1785
remain outside. This is a gameplay source-owner proof, not
complete server parity or performance measurement.
