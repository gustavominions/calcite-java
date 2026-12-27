# Stock plain profile target hints

Native CAL-165/#1808 `src/command/dispatcher.calx` `suggest_entities`,
`Hint.Name`, uses the current known players and `suggest_matching` on the
replacement range from the argument's start. Source `src/test/commands.calx`
1997 expects `Mate` at `19..20` for `/gamemode creative m` when the known
names are `Bot` and `Mate`.

Java's actual scalar completion dispatch now has that exact plain,
nonempty profile-name branch on the existing stock player target paths:
gamemode, give, clear, recipe give/take, loot give, item replace/fill/
override/modify entity targets, the corresponding six item from-entity
sources, and execute as/at/positioned as/rotated as. Nested already
projected execute paths use the same native pinned cursor. The owner
supplies the current admitted Play roster through its existing lazy
callback; the provider does not touch a roster for unrelated requests,
unknown destinations, empty or selector arguments, or insufficient
permission. Verified plain profile names are matched case-insensitively
with the native word-part rule, exact typed text is suppressed, and the
existing suggestion accumulator provides order, tie handling and cap.
Native joined order is retained for stamped snapshots, without sorting
an already ordered cohort. No new player visibility, authority, command
tree, entity/option/selector execution, or wire capability is introduced.

The current plain suggestion response has no tooltip representation.
Native mixed empty NameOrSelector hints, `@p`, `@a`, `@r`, `@s`, `@e`,
`@n` and option descriptions require translated tooltips, so they remain
outside this focused slice instead of being emitted inaccurately as
plain text. Also excluded are quoted/invalid profile hints, broader
entity/score/ordinary/signed-message routes and unprojected modifiers.
The existing selector and command permission/target validators are
unchanged. #1808 remains partial.

`StockPlayerTargetSuggestionsTest` checks the original native source
fixture and 24 additional source-state rows over all three operator
levels (75 checked packet ranges/choices), including the 20 existing
plain target/source paths, UTF-16 nested range, case/underscore match,
exact typed suppression, refusal and zero unneeded roster lookups.
`StockScoreHolderSuggestionsTcpTest`: two existing encrypted local
verified fixture clients through the actual cohort callback wrappers.
Seven authorized target queries return the active peer, low-op and
selector/empty mixed requests make no target roster read, and applying
the suggested Bob name to the existing gamemode owner changes only
Bob's live mode; Alice stays survival. After Bob retires his name
vanishes on a fresh query. Existing score-holder/enable mutations,
healthy saved exits, and reopening both current player files pass.
This legacy TCP fixture does not attach the stock vitals serializer
that stores `playerGameType`, so cold mode persistence is not claimed.
Six other parser/suggestion suites and the existing guest suggestion
TCP wrapper also pass. No official-client claim.
