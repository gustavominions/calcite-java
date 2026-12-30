# Existing ordinary stock checkDespawn ordering

Native Calx `0a957126`, `world/entities.calx Entities.prepare_mob`,
checks despawn before any mob body tick. `Mob.check_despawn` is not an
alive-only predicate: an already dying mob can be discarded in peaceful or
strictly beyond the ordinary hostile 128-block boundary. A native discarded
body is marked removed before living-only base, effects, ambient and thinking
checks; even deathTime=19 cannot emit event 60 after the prior discard.

Java previously checked this after the body timer/health/effect phase, and
the dying branch skipped it entirely. Move the existing check ahead of that
phase after the existing slime owner refusal. Do not change the listing cut,
geometry/admission gates, player roster, persistence rule, distance and RNG
predicate, or normal corpse retirement/death-event owner. The listed but
non-ticking route retains its existing early check.

The source witness `java/tools/reference/stock_living_despawn_order_fixture.calx`
uses actual `Mob.loaded`, `Entities.tick_next` and `Entities.take_shown`, not an
independent second predicate. Its 62 pinned rows cover 22 routes:
ordinary NoAI zombie, blaze and cow; alive lethal burn, corpse death 15 and
19, immediate and delayed peaceful, strict 128 / 129 distance, persistent
hostile at range, inactive/unlisted and listed-only turns, native ordinary
death vs discard, and native load after physical saves.

The Java test uses the held stock terrain owner and actual entity MCA writer.
It reopens Anvil after every turn, compares native health/death/fire/motion,
raw body random state, existing row fields, terminal event count, and checks
there are no drops, XP, or new body constructors on discard. Nine routes cold
reload during their trajectory; all terminal rows remain absent after
another cold reload. Listed stale-cut refusal does not advance the body.
The previously published Java source fails the first native peaceful
retirement: zombie stays in the MCA with DeathTime=16.

This correction does not add spawns, new kinds, riders, custom/player/plugin
authority, general AI, or a native-equivalent claim for unsupported roots.
