# Existing qualified player score holders

Native `server/network.calx::change_scores`, `operate_scores`,
`holders_of`, `player_holder`, `shown_of`, `tracked`,
`world/scoreboard.calx::touch/set_value`, and
`server/play.calx::team_display_name/decorated` at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (#1787).

Previously, a qualified stock player selector (for example
`@a[name=Alice]` or `@a[limit=1]`) that already resolved an owned roster
player and their existing followed-score row used the older full
scoreboard snapshot republish path. It also used literal holder feedback
and did not follow that player's exact static name component. The native
holder found by the same selector is the same player holder as a bare
selector, with its actual team-decorated display and feedback hover.

The already-resolved, uniquely named player can now use the existing
static followed-display and staged native score-delta owner when the
qualified score key already exists. Name get/list feedback, same-value
display changes, no-op suppression, selected multi-source operations and
swap target/source order use the same native components and score body
logic as ordinary names. A source score that is only read does not
resolve/change its auto-display, even when its objective has auto-update
or a read-only criterion. The fallback operation result total now adds
each target's **final** value once, not each intermediate source update.

No new selectors, permission, UUID or nonplayer lookup, dynamic name
evaluation, missing qualified-score touch/admission, unsupported team
visual or plugin/guest authority. Bare/literal existing admission,
readonly write refusals and the stronger Java transactional failure
fence remain unchanged. Unsupported team display still takes the former
fallback without inventing a native projection.

## Native and physical evidence

`stock_score_qualified_fixture.calx` calls the actual pinned native
selector parser, `Scoreboard.touch/set_value`, native component and 779
packet writers on an explicitly supplied three-player directory. It
uses the verbatim extracted name/decorated helper functions
(SHA-256 `125d3a0c0d998561a65c070b63b7357d26461d4ceebe36ab4b57caf02071b38b`)
and native `tracked`
(SHA-256 `6e64a7e26704cbd3651d75f4b2634667c34fab3bc633943607853febdb8cbc7b`).
Compiler d41d6e119a66, output
`stock-score-qualified-native.tsv` SHA-256
`5ee1952e81beef36ae28257dd4c6c7553a54688148d819b22edf550f67fbb067`.

`StockScoreQualifiedOwnerTest` runs eleven actual native-derived commands
against the exclusive saved scoreboard owner: 10 exact raw changed score
bodies, eleven raw feedback component NBTs, and all twelve physical
score-value / display-NBT hashes following every command. Seven exact
physical rescue-journal records and cold reopen; no writes or scoreboard
bodies for the unchanged value/display, alias, or read. Existing readonly
health source is read without changing its display, qualified followed
source update on swap, native arithmetic total, get/list hover, op1 and
division-zero rollback, and unsupported team fallback final-value total
without changing the old publication/authority. The previous build fails
on the first command's literal feedback (also republished the whole board).
This checks physical values/displays and exact Java journal/cold images,
not equivalence of every native serialized existing-score field.

Five prior focused regressions passed, including exact existing static
followed score wire SHA d0eb8b1b…, operation touches, operation delta
(19 journal records, existing seeded physical SHA 4df634db…), static
feedback and listing. The old qualified no-op fallback expectation is
replaced by native zero score packets; prior static digest is unchanged.

## Scoped actual owner performance

`StockScoreQualifiedOwnerTest --bench`: 1,024 additional tracked score
rows, an already-current followed value/display, repeated actual
`scoreboard players add @a[name=Alice] auto 0` on the real exclusive
saved-data owner. Prepare identical deterministic physical fixture before
timing. JDK21.0.13.1, CPU6, -Xmx768m, -XX:ActiveProcessorCount=1,
A/B/B/A/A/B; three fresh JVMs per implementation, 100 warmup calls and
five rounds of 30 measured calls/fork. Pooled medians of 15 rounds each:

| Per existing followed no-op command | previous | delta |
| --- | ---: | ---: |
| elapsed | 1,946.132 µs | 559.745 µs |
| thread CPU | 765.540 µs | 201.294 µs |
| allocated bytes | 333,257.600 | 29,104.000 |
| scoreboard bodies | 1,042 | 0 |
| scoreboard bytes | 19,889 | 0 |

3.80× scoped thread CPU speedup, 91.27% fewer allocated bytes and no
redundant scoreboard transport. Same physical SHA-256
`956a2cfed0778a9ec3a22c885144049a2439fad487dc902ed5d7dcf212305e5c`
before/after every round in all six forks. Elapsed host contention varies;
the separately measured thread CPU and allocation are the scoped result.
This is a stock scoreboard command owner result, not whole-server TPS or a
native elapsed speedup.
