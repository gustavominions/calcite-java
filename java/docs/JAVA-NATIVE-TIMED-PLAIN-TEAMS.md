# Native timed written-past recovery: plain stock scoreboard teams

CAL-3247 / #1838, native 0a957126. The existing timed scalar scoreboard
slice now also accepts its actual plain team rows. Native
`world.scoreboard.team_tag` writes Name/DisplayName, optional color,
literal prefix/suffix, nonempty membership and omits default policy;
`assemble` names the ordinary and team-color display slots.

The guarded current GZIP scoreboard cut admits only canonical plain
team identities with literal text and known sixteen colors, globally
unique supported member names (including simple fake holders), and
the default friendly-fire/invisibility/visibility/collision policy
that the existing stock team owner actually owns. Explicit known
true/always defaults or native omitted defaults are accepted as exact
bytes, not normalized. Team-color sidebar keys must be registered
colors and refer to a known scalar objective. Missing/malformed names,
duplicate teams or memberships, non-default gameplay policy, unknown
color, rich text, malformed lists or display keys remain refused.
Earlier scalar objective/score restrictions remain. This does not
admit arbitrary team NBT, rich components/formats, new team policies,
generic saved files or provider storage.

No new marker or witness format is needed: the existing scoreboard
raw original SHA binds the entire score/team file, and its exact
before-image/immutable timed selection/owner lease/durable journal
retirement gates are unchanged. No live command, team, scoreboard or
player authority changes.

The actual stock team/scoreboard commands produce physical journal
records for team create, plain display/prefix/suffix, join and
move (including hash-colliding fake holders), colors/reset, removal,
scalar scores and color sidebar. Both normal mixed scalar/team and
pure team boards are verified through private copy and actual cold
owner's complete join packet bytes. Earlier/equal/later mtime,
emptied board, persisted stale-body cut, interruption after mixed
command storage but before scoreboard publication all preserve exact
original/after-images, archive and witness. A separate 37-write
actual saver exercises all sixteen colors and sidebar color keys,
retaining the readable explicit-default current file exactly. Eight
added malformed/duplicate/rich/unknown-color/member/policy/slot
controls retain the source, 26 total recovery controls with scalar
tests. This is a physical source-derived Java fixture, not a native
binary or real power-loss claim; rich/non-default policies and
broader source families remain outside the scope.

Follow-up: [existing stock map data](JAVA-NATIVE-TIMED-STOCK-MAPS.md) is another narrowly validated timed ordinary file family; map allocation and guest authority remain out.
