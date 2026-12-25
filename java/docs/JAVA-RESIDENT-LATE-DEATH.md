# Resident late-step current-health gates

Native Calx 0a957126, `world/mob.calx::inside_walk_resolved`,
`world/living.calx::check_fall_dy` / `fall_checks`, CAL-3051:
skipping the dead body's inside walk does not skip its later
fall-damage check. A witnessed ordinary dry grounded corpse therefore
resets pending fall; this corrects the earlier neutral-floor slice.

The native ageable late step emits forced-age particles even once
the body has died, but advances the age only while it is alive
(`world/mob.calx`, AgeableMob.aiStep). Its chicken step applies
the flap motion before checking life, but does not decrement the
egg timer or lay unless alive (`chicken_step`). A lethal fall or
other owner effect after the early death gate can therefore reach
the late step with zero health.

The Java owner passes current life to its existing AnimalGrowth
timer, rather than unconditionally ageing, and checks current life
before decrementing the chicken's egg timer. The forced-age and
lock-particle timers still follow their existing helper. This does
not implement previously absent dead-body travel modes, every
inside effect, or native game-event presentation.

Directed owner tests:
* The previous actual corpse seam test now verifies pending fall
  resets on the witnessed grounded ordinary travel, while the
  unsupported blocked fallback remains untouched.
* A fed Age=-1 calf really lands lethally on a held stone column.
  It remains a baby and still emits the one forced happy particle;
  its surviving control grows into adulthood.
* An adult chicken due to lay an egg is killed by the actual
  owner Wither damage callback injected at its movement boundary
  (not a claim that vanilla chickens suffer ordinary fall damage).
  It retains EggLayTime=1 without an egg or egg sound, while the
  surviving control lays and resets the timer.
* All are observed through the existing owner and physical entity
  Anvil flush/reopen.

The previous integrated source fails all three isolated regressions
(pending fall 4.25 instead of 0; dead calf grows; dead chicken
resets its egg timer). The corrected source passes the same tests.
