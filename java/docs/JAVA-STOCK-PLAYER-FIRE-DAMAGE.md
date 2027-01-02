# Stock player nonlethal lava and fire

The currently held ordinary Survival airborne stock lava owner now
includes the actual enabled fire rule, attackerless lava damage and
periodic dry `on_fire` after a proved lava turn. The earlier
[rule-spared lava source](JAVA-STOCK-PLAYER-LAVA.md) remains valid.
Pristine pinned lava and on_fire registry entries verify burning hurt
sound, exhaustion, scaling and the relevant native damage tags; the
stock entry/hurt-player criteria are quiet for this unarmed fire hit.
The existing direct-player damage/vitals and statistics owner handles
full hits, cooldown excess and ignores. No new damage callback, movement
admission, packet acceptance, check, or external authority is added.

The native base periodic hit uses the retained pre-countdown effect,
then ages a fresh base hurt time; inside lava tests the effect after
its normal countdown/promotion, performs the certified ignition and
applies damage at the temporary body. The full hit uses the actual
registered player hurt sound excluding self, damage event and settled
velocity feedback. Every accepted lava hit (including cooldown excess)
draws exactly one float from the returned private player cursor for the
generic burn sound, heard by everyone including its owner; ignored and
immune hits draw nothing. Level sound seeds stay independent. Actual
health, cooldown, exhaustion, damage_taken statistic and dirty data
are presented through existing owners without changing the body velocity
on damage. This only continues a known ordinary dry burning body after
the actually certified lava branch.

Lethal hits, armor, absorption, other effects or callbacks, unknown
criteria or reads, saved visual fire, silent players, saved entity
invulnerability, mixed fluid, foreign or grounded colliders and lost
history do not enter the new active damage owner. Unsupported fallback
and existing movement/authority gates are unchanged.

The native fixture `stock_player_fire_damage.calx`, pinned Calx
0a957126, executes actual Living hurt, PlayerEffects countdown,
fluid-current/body travel and native inside collector, dirty data/health
and velocity serialization. The Java fixture uses the real held player
owner, persisted terrain and cold player files. All 120 rows are
byte-identical, including registered positional sound parameters,
audience, seed order, health and damage packets, raw velocities, exact
effect notices and resident read order. SHA-256:
`d8a077d063695728a4cc05ffbe0c8bf6df7aa2f579970e25f555d04ff4b96ccf`.

8 full lava hits, 4 full periodic base hits, 4 excess hits, 62 cooldown
ignores, 34 Fire Resistance immune turns, 12 private burn draws,
2 effect updates, 6 removals, 240 temporary/snap views, 120 physical
cold files, 16 real UNKNOWN receipts and 5 refusal controls.
No additional terrain loads or edits, and no whole-server, lethal or
official-client parity claim.
