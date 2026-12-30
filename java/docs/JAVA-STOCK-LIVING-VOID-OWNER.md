# Stock living baseTick below-world owner

Native Calx `0a957126` `Mob.base_tick_to_air` applies four points of
`out_of_world` at the entry feet strictly below min_y−64, after the base
fire pulse and before air and living counters. The old Java living owner
instead discarded every ordinary body immediately at the end of travel.
The base phase now uses the existing resident damage reservation and
retained-body death owner. It no longer mistakes leaving build height for
instant removal. Slime admission/return-to-opaque and specialized owner
remain as they were.

Native vanilla damage tag bits for out_of_world are 0x320200c2: no
knockback, bypasses invulnerability, armor and resistance; **not**
bypasses_cooldown. Stock general Protection requires the negation of
bypasses_invulnerability and other stock protection kinds do not match
this damage. The damage reuses ordinary cooldown/absorption/health and
death reservation. It is not a panic_causes tag and does not acquire
an attacker or new damage authority. Existing death/drop reservation is
reused; this is not new general loot parity.

All active ordinary mob turns now also decrement the positive
PortalCooldown before base effects through the shared ResidentBodyTimers
save representation. Negative values are preserved, typed numeric input
canonicalizes on save, and an unticked listed body does not advance its
counters. Portal transportation and dimension transition are unchanged.

For admitted stationary adult NoAI/NoGravity stock roots already at or
below the void threshold, the actual native constructor receipt also owns
body ambient/hurt/death pitch and raw random progression, including the
silent draws, while the mob-drops rule is false. The existing held
ordinary roster, known stock variants, zero movement, no equipment /
complex attributes, and at most the plain resistance effect are checked.
An uncertain or lost seed never claims a second constructor or restarts
an ambient stream. No different spawn, player, guest, plugin, portal or
registry authority is introduced. Active AI, motion crossings, loot-enabled
death, effect combinations and client sound/event routing are not claimed
as exact subprofiles here.

`java/tools/reference/stock_living_void_fixture.calx` runs actual
`Mob.loaded`, `Entities.tick_next`, `Entities.take_shown` and native saved
bodies, with default native stock damage tags. Its 1,834 frozen rows
cover 74 trajectories across the seven existing ordinary living species:
cow, mooshroom, pig, sheep, chicken, zombie and blaze. They include
permanent and temporary invulnerability, resistance V, positive/negative/
maximum/short PortalCooldown, canonical empty attributes and FallFlying
false, strict boundary and below-threshold feet, listed-only pause, cold
reentry (the transient cooldown restarts) and native event60 retirement.

The Java physical owner test runs those same 74 trajectories under each
of the two existing native constructor sources, for 3,668 frames. Every
turn cold-reads the actual entity MCA and verifies typed health, deathTime,
hurtTime, in-memory damageCooldown, PortalCooldown, invulnerable_time,
resistance duration, exact feet and motion, raw private random, native sound
name/volume/pitch, terminal event reason, and no extra constructors, drops
or XP when the gamerule forbids them. It also verifies whole-record
unticked controls, full cold final payload, and uncertain reservation
refusal. No synthetic unit-level damage predicate stands in for the
native body tick. The previous Java code fails the first non-silent
cow frame: no native hurt voice, and its instant-discard branch does not
retain the required body.

Eleven previous resident combat/lifecycle/ambient regression suites also
passed in the isolated candidate class overlay. The existing nonliving
body-timer fixture fails on the exact same missing held terrain activation
in both the candidate and baseline of that overlay; it is not claimed
here as a fresh regression pass. The reference is a native source result,
not whole-server parity, playability or performance evidence.
