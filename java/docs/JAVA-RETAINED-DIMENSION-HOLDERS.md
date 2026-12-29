# retained dimension holder and identity freeze

Calx `0a957126` builds the selected synchronized dimension table from
the effective resource winners. It reads dimension holder sets against
the built block tags and freezes synchronized timeline and clock holders.
The ordinary Java owner previously inspected only newly decoded holder
references. A retained stock dimension could keep a missing infiniburn
tag in its actual bound network compound. Also the ordinary type group
was skipped by the filtered-stock-ID fence: filtering the unused caves
dimension retained an unwanted stock row in the bound table.

The physical owner checks every existing dimension type before returning
the final registry: no unsupported filtered stock identity is retained
unless an actual selected file replaces it. Native can remove the
unreferenced caves entry, but removal/remapping of those stock ordinals
is not added here; Java refuses explicitly instead of publishing the
wrong registry. The final holder validation reads the effective existing
dimension compounds in numeric order and verifies their actual block
infiniburn, timeline and default clock holders. Authored direct/list
holders use the same existing bound registry and static block identities.
An empty built tag is distinct from an absent or failed tag. A selected
same-ID replacement does not inherit the old stock holder requirement.
The same check covers a derived nonpristine incoming table even if the
world has no selected changes; the pristine stock fast path is unchanged.

The native reference runs actual selected-folder loading with the local
pinned stock JAR, including the native filter metadata parser. Eight
authored selections demonstrate:
- Five accepted native worlds: stock, filtered/replaced caves, restored
  and empty stock End infiniburn tags, and an End definition with a
  direct stock block holder instead of the filtered old tag.
- Two native load refusals due to a filtered tag and a failed required
  tag value respectively. Java now reports the corresponding missing
  built holder rather than admits the unchanged stock dimension.
- Native removes the remaining caves ID from an unreferenced filtered
  type (four dimensions become three). Java fences this unsupported
  identity removal; previous Java returned four.

`RetainedDimensionHoldersTest` checks both cold opens of each accepted
physical initialized local world, 2,776 authored full/compact native NBT
bytes, exact native ordered registry IDs, the actual final End infiniburn
tag members or absence, and unchanged unrelated stock dimension bytes.
Three refusal cases refuse on retry as well, all eight repair/cold opens
return identical stock packets, and an inherited no-pack bypass refuses
without poisoning the verified base. Pack bytes and generator settings
remain unchanged. The previous production path demonstrably admitted
both the removed ID ghost and the missing block-tag reference.

Native reproduction (disposable pinned source):

    python3 java/tools/reference/retained_dimension_holders_inputs.py "$inputs" > "$result"
    cp java/tools/reference/retained_dimension_holders_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/retained_dimension_holders_fixture.calx -o "$fixture")
    "$fixture" "$stock_jar" "$inputs" >> "$result"
    cmp "$result" java/src/test/resources/calcite/pack/retained-dimension-native.tsv

This neither changes registry IDs nor adds a world/provider, guest,
permission, execution or client admission. The broader stock block tag
dependency graph remains outside this holder-integrity check.
