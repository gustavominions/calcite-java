# Stock saved creaking home and held heart identity

Native references: Calx `0a957126`, CAL-3116/#1741 prerequisite,
`world/mob.calx:Mob.made,creaking_home,creaking_set_home,
readAdditionalSaveData,addAdditionalSaveData`;
`world/entities.calx:creaking_homes`;
`server/network.calx:read_entity,heart_creaking,heart_protects`.

A stock creaking's `Mob.made` allocates its shared constructor ID and
seed, then builds a *special* Brain on the private body's RNG stream.
Native `home_pos` binds the creaking to a heart and changes navigation,
maluses, fire immunity and portals; the ordinary adult Java animal/
zombie movement owner cannot stand in for this constructor.

The genuine physical saved entity owner now selects a canonical
alive stock creaking root with a finite position/motion/rotation, its
saved UUID and literal three-int home. The root must belong to the
already held source column, with no custom/nested body ownership and a
unique identity. It reserves the shared native constructor ID and seed
in source row order. Its original root remains opaque and physically
unchanged, including the Brain: no generic mob, collision, damage,
movement, tracker or AI admission follows. Cold activation reserves a
new shared constructor identity again, as the native read path does.

The owner's indexed read-only saved-home roster supplies the actual
source column and saved UUID/home pair. A held heart relation uses an
existing stable stock terrain document only. The real block must be a
creaking heart and its unique physical block entity must contain the
same creaking UUID; a wrong block, absent/mismatched UUID, duplicate tag,
stale before-image, withdrawn/ambiguous source or unheld home cannot
yield a positive relation. Querying a foreign column does not acquire
tickets. The opaque row remains a conservative resident-presence
constraint rather than granting any new authority.

This is deliberately **not** `EntityList.creaking_homes` of ticking
live mobs, not a call to `set_heart_protects`, and not the cross-region
heart removal/TNT/player attribution fix. All those depend on the
missing creaking-specific runtime, including its alive/death/brain/
body behavior and real source attribution. No generic authorization,
recipient or target action was enabled.

## Validation

`StockSavedCreakingHomeTest` creates actual physical entity Anvil
roots and physical terrain region heart tags. Seven stock roots expose
their original home/UUID and ordered constructor identity; the second
cold read reserves another seven IDs/seeds. It checks matching, wrong
block (even with an old saved matching tag), mismatched, missing and
duplicate heart tags; an independent column moves from unheld unknown
to held matching without any extra demand, then the real held block
changes away and back. It verifies unchanged raw saved roots, opaque
collision guard, cold/withdrawal/stale sidecar, cross-column duplicate
refusal and seven malformed/unowned/custom controls. No live mob or
protector is manufactured. Native source is the reference; this is not
a newly executed native binary.
