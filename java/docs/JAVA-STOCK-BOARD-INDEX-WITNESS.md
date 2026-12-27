# Native scoreboard holder and team indexes

Continuation of #1787 (large scoreboard/team handling), source
world/scoreboard.calx::Scoreboard.scores / team_of at synchronized
Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.

Existing Java StockTeamBoard now keeps the native reverse member→team
index, and each team's unique membership uses hash lookup with its
existing native bucket ordering preserved. Immutable ordered views
are cached; the lexical team list <name> sort takes a separate copy.
Staging shares an unchanged reverse index and detaches on membership
mutation, so a refused write cannot change the prior committed cut.
Moves/removals repair the index, including removal of a whole team.
No saved policy, command permission, selector, or gameplay expansion.

The actual StockScoreboardCommands owner maintains the native
per-holder score key grouping beside its existing ordered flat
persistence table. One-holder list/reset operations no longer inspect
unrelated scores. New rows, objective withdrawal, reset, restore
and denied-save rollback repair the holder index. HolderNames'
separate native lifetime and stored row/packet order are unchanged.

## Java 21 verification

StockBoardIndexOwnerTest starts with a real saved world containing
2,048 members over 16 teams and 6,144 score rows. It exercises
score reset, team move/leave/removal, objective deletion, all-score
reset, copy-on-write prior cut, actual denied write and cold reopen.
Every retained physical score and member row is checked against its
new index. Semantic feedback keys, exact emitted team/objective
packet bodies and deterministically seeded final compressed bytes
produce the same digest before and after:
67d725a29f4076f8a54ceb60e9772e1ab952a26dfc74bdb29ad9ea897cb23391.
Reply component field order is not hashed (the existing unrelated
Map.of construction varies by JVM); feedback keys are asserted.

Ten prior suites passed, including 78 native team outcomes / 154
packet bodies / 70 rescue batches, 14 static visual outcomes / 21
packets / 11 batches, 61 team suggestion rows, 202 holder rescue
batches, stock scoreboard rollback, 28 visual commands, 13 numeric
codec rows, partial color recovery, 84 holder and 70 scoreboard
suggestion rows. No throughput measurement, full native lent loot
snapshot/UUID bookkeeping, or full revision coverage claimed.
