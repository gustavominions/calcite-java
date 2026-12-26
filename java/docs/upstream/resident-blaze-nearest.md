# Ordinary Blaze nearest-player continuation (#1785)

Pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

Native Blaze.registerGoals registers an every-tick BlazeAttackGoal and
the standard full-pass NearestAttackableTargetGoal over visible players
(`world/mob.calx` `self.add_seek(2, SEEK_PLAYER, 10, true)`). Its
`Targeting` defaults to unseen_memory=60; `targeting_continues` uses
`reduced_tick_delay` (30) on the full target pass, an inclusive follow
range, and resets unseen ticks only when that pass sees the player.
The separate BlazeAttackGoal's charge and last-seen clock still run
every tick, including reduced passes. Previously the actual Blaze
player selection stayed in the old 60-world-tick continuation branch
instead of the already ported ordinary zombie target-goal branch.

Share that native continuation lane when the existing Blaze owner
actually selects a nearest player. Hurt-by targets, ally alerts,
immediate player presence/team checks and the existing acquisition
scheduler remain separate and unchanged.

The source fixture extracts `targeting_continues`, `goals_start_at`,
`reduced_tick_delay`, `Targeting`, `BlazeAttack`, `blaze_goal`
and the exact squared distance calculation. Only native ray receipts
and action hosts are substituted; the fixture begins with a selection
receipt, not a claim that Java's legacy acquisition RNG matches native.
The Java test obtains the actual first selection through the live
entity owner, edits a real held stone block and independently verifies
the exact visible/blocked vertical ray. A target below the Blaze keeps
the ordinary dry no-gravity body static, away from its hover threshold.
The test compares actual target identity, charged metadata and launched
fireball receipts for 346 native source rows over six NBT/Anvil scenes:
both tick/ID parities, a visibility reset on a reduced pass, the
inclusive range versus strictly-inside attack range, the complete
ordinary charge and three-shot sequence, and a visibility reset and
resumed shot on the full pass after prolonged occlusion.

The previous owner fails at odd-ID tick 62 (one tick early), at the
reduced out-of-range tick 2, and at the later full-pass memory reset.
The existing actual fireball owner produces all four expected launch
receipts; six physical Anvil reopens reset transient target and charge
state. Full native acquisition/AI/body RNG, moving-body steering and
attack geometry, plugin target assignment and record/replay are not
claimed. No authority, command or species admission is changed.
