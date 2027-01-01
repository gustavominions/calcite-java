# Native trunk and foliage placers

At Calx `0a957126`, `worldgen/trees.calx` decodes each configured tree into
`TrunkKind` and `FoliageKind`. Java now retains immutable typed placers for
all ten trunk and twelve foliage variants. Parameterized trunks retain
their integer providers; cherry and poplar foliage retain their floating
probabilities. Preparation consumes no placement RNG. Growth still uses
the existing position, state-provider, root, decorator, lighting, and
publication owners. It no longer parses trunk and foliage JSON in each
branch, row or leaf.

This also fixes a real geometric difference: native `upwards_branch`
starts its height cursor at `current + branch_pos`. When the offset already
exceeds the tree height, no branch step executes, but the two end foliage
attachments still use that initial elevation. Java had initialized the
cursor to `current`, collapsing these attachments. Seeds 0 and 1 of a
supplied bounded tree previously gave the same wrong output and now match
their two distinct native transcripts.

## Evidence

Pinned native source `src/worldgen/trees.calx` SHA-256
`cf93e99af0972efd4fb40b98991d839dad8411b5e1795a53f1fe1b145858a99e`;
release rig `ff3db0fa` compiler, binary SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.
The native `features` adapter (v10) and Java actual placement returned
38 byte-identical complete frames, 2,226,092 bytes. Thirty are fifteen
named official definitions at two seeds, covering every trunk and
foliage kind. Eight are the upwards-branch offset witness. At the parent
revision 36 matched; the candidate matches 38. Four separate lifetime
controls mutate the two input maps after preparation: the previous
feature must continue producing its original complete nine-chunk and
RNG transcript, while re-reading the now-invalid definition refuses.

The focused crown rows, decorator plans, and grow-list suites also pass.
Grow lists compare 3,391,488 native region cells plus three physical
cold tree centers. No new feature type, entry point, or runtime admission;
no generic performance or complete-worldgen claim.

Reproduce the receipts using
`python java/tools/reproduce-stock-tree-placers.py <rig> <native-src> <jsonl> --raw-dir <raw>`.
The pinned stock jar must be available to the native adapter. Compile the
Java production and test sources, set `CALCITE_TEST_PLAY_ASSETS` to the
verified 26.4.1 projections, and run
`calcite.world.StockTreePlacerPlansTest <raw>`. The optional raw directory
enables complete byte comparison in addition to lengths and SHA-256.
