# Native static objective creation, score rows and command feedback

Sources: `src/server/network.calx::scoreboard_command`, `add_objective`,
`set_display_slot`, `change_scores`, `reset_scores`, `enable_scores`,
`name_scores`, `operate_scores`, `tracked`, `objective_shown`,
`named_holder`, `player_holder`; `src/world/scoreboard.calx::objective_tag`,
`score_tag`.

A new health objective starts with hearts, as native `add_objective`
requires. New objective rows omit the default dummy criterion and
integer rendering; a newly created static score row follows native
`score_tag` (zero omitted, locked true unless explicitly unlocked,
optional display/format), with the source JavaHashMap field order.
Existing loaded rows and physical fences are preserved.

Ordinary command success feedback now keeps native bracketed objective
titles and their hover. Already admitted static player holders reuse the
native name component with feedback hover; wildcard/fake/offline holders
remain literals. No new selector, entity/UUID, display data, privilege,
chat path or recipient is introduced. The native set-zero
`CommandResponseTracker` counts zero nonzero holders even while all
selected rows are actually set to zero. Thus even a single fresh set-zero
uses the multiple-result feedback with count zero, but still saves its
locked score and publishes its tracked fresh body. Add/remove count
all admitted affected holders, and fixed get keeps its signed typed
result independent of presentation changes.

`StockScoreStaticFeedbackOwnerTest` opens the real exclusive saved
owner and checks native-source-transcribed exact raw feedback and
scoreboard bodies: 25 static commands/feedback, 22 scoreboard action
bodies, 20 physical journal records. New health/dummy/trigger objective
rows, fresh zero/nonzero/visual/format/unlocked score rows are checked as
exact NBT bytes in native field order. Health starts with the pinned raw
hearts Add body `6d026870000800064865616c74680100`; explicit integer/
hearts edits, tracking, removals and cold reopen are verified separately.
Set-zero multi/single no-op, signed get, player feedback hover, readonly
and permission failure, quiet, and cold physical bytes are covered.
Feedback SHA-256 `3517207766aaa8308d5a065d6b4f78612f0dc7b1e019315d841c608cb367eb90`.
Scoreboard SHA-256 `d10088c8a08e49fc54d2d524ef89dd328b631161236fd12d30918e64e432a97d`.

Prior physical/action packet digests and expected counts remain unchanged;
their previous incorrect zero-result feedback strings and single changed
live-holder literal are updated to the native source. This is a scoped
#1787 static owner witness, not a fresh native process test or claim of
criteria gameplay/region lending, orphan object lifetime, arbitrary
dynamic component evaluation, UUID/entity resolution or full parity.
