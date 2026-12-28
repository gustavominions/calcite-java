# CAL-3267 named ordinary entity/saver archive cut

Source: ellipog/calcite 51b92b4ddb324e4d7ac360b6e753dc1d966f07c3 (#1838).
Native recovery moves the complete oversized-source journals into the
changing attempt before ending it. A later process must find them
under either original name, even when the entity thread's journal
and saver's journal were moved separately.

The actual stock startup/marked recovery owner previously admitted only
journal-N.bin names, despite the offline ordinary replay reader
having support for named entity-thread journals. The changing attempt
now admits a complete canonical
entities-minecraft_{overworld,the_nether,the_end}-N.bin
source only with a retained oversized ordinary recovery. Every record
must be an ordinary entity record for the exact named stock dimension
and be inside its own entities folder. No provider, section, POI,
foreign realm, terrain, arbitrary path or incomplete named source can
enter the marker. The original ordinary saver-only/no-op retirement
owner is not widened.

The same marker hashes and names both sources, verifies their exact
union across the active and recovering directories, and verifies each
named source before replay. The existing exclusive stock lease, source
level and region validation and exact before-image/archive fsync
remain. Each original name moves into the same attempt before it can
be renamed applied; duplicate/missing/changed original source
continues to fail closed. No entity log is started or synthesized
while replaying the saved source.

JDK21 physical test covers actual independent ordinary named entity
journal plus the oversized saver: one physical entity slot restored,
two readable terrain replacements, one original newer slot retained
and one omitted-only slot left absent, exact three oversized notices
after actual cold startup. Four halted JVM cuts before first change,
after moving either journal alone and after moving both; tampering
with either moved journal refuses without retirement or world
mutation. Complete original journals, marker, entity MCA and terrain
MCA before-images archived. Direct actual initial stock startup also
succeeds, with foreign-dimension entity and terrain-in-entity-source
controls rejecting before physical changes.

Original five saver-only split cuts remain green. This closes the
named-log portion of CAL-3267, not all #1838: the native combined
timed-written-past test also includes level publication and a damaged
out-of-bounds omitted slot that was cleared by another operation.
Those broader mixed timed owners and repair semantics stay guarded.
