# Entity collision section admission

Original Calcite CAL-3059 (#1785, 355415963) introduced
`Aabb.found_from` in `src/world/collision.calx`, used by the swept move
in `src/world/body.calx` and hard-box query in `src/world/entities.calx`.
The native search visits entity feet sections two blocks past each X/Z
edge and four below the queried area. If every collider side is <=4, a
collider already found to intersect needs no section exclusion. Larger
boxes use their X/Z center and bottom Y sections, each coordinate floored,
narrowed with saturation and shifted by four. This retains exact section
bounds, including negative and boundary coordinates.

Java now applies the rule to its existing body swept-entity collision set,
movement hard-contact queries, and orb's current hard-collider observation
that decides whether gravity is suppressed. The existing small-entity path
and physical clipping are unchanged. The geometry owner still supplies
the list of relevant hard colliders; no new species or live registration
is added.

LargeEntitySectionCollisionTest uses the native cal_3059.searched cases
and reproduces the tall-box feet-section distinction at y=-48/-49 in the
actual body clipping primitive, hard-contact search and orb gravity.
BodyKinematicsTest, AuthoritativeMovementTest, ExperienceOrbTest
(11 exact native movement checkpoints) and OrbMotionSaveTest
(5 exact Calx save rows) also pass. This is not the full native server
scaled-shulker/falling-sand/TNT scene: large shulker entity gameplay is
not yet a supported Java resident species. No performance claim.
