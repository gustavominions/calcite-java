# native structure density support

The previous Java beardifier used an enclosing piece/junction box expanded
by 24 blocks. That was broader than necessary for normal pieces, but
could cut off legitimate density when a jigsaw piece's ground-level
delta places its support outside the piece. The existing
`StructureReferences.gather` → `StructureBeardifier` → `NoiseTerrain`
owner now uses exactly Calx's `Gathered.finish` support extents:

- BURY: X/Z 5, ground Y ±11.
- BEARD_THIN: X/Z 11, ground Y -12/+11.
- BEARD_BOX: X/Z 11, ground Y -11 through piece top +11.
- ENCAPSULATE: X/Z 11 and piece Y ±11.
- Junctions: the exact signed kernel offsets [-12,11].

Invalid or inverted support does not invent a box. The extra native
bulk beard kernel's 13,824 entries are now shared in the Java static
kernel too; where the ground offset equals the kernel's Y offset, the
same native f32 contribution is read rather than recomputed. Other
beard-box points retain their existing scalar arithmetic. This is not
an approximation or a whole-server performance claim.

`StructureBeardifierTest` streams 392,574 individual native f32 values
and eight bounds from Calx 0a957126, including all 13,824 junction kernel
entries, shifted and inverted support, mixed adaptations and the existing
SHA-256 regression. Its actual ordinary terrain fill gathers the jigsaw
piece, produces 1,040 changed blocks using the corrected support, and
cold-reopens all 98,304 generated states from a physical TERRAIN MCA.
No new structure publication owner, ticket or mob authority is admitted.

Reproduce the reference with
`java/tools/reference/reproduce-stock-beard-support.sh <calx-checkout> <compiler> | gzip -n -9`.
