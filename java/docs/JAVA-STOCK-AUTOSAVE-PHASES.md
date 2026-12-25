# stock autosave metadata journal and target phases

Native CAL-3049 (#1748), D2647: synchronize the full-save journal batch before
its target files, keep an earlier base and its level identity until every file
qualifies for the later base, and let subsequent journal records continue while
file writers run. The actual Java stock clock metadata owner now has separate
stage/seal and target publication phases. The live OnlineWorldFactory autosave
calls these distinct operations, retaining its existing synchronous completion
until the large-journal base/lifecycle is ported.

The owner captures clock, weather, border, difficulty, rule and level metadata
for one turn, stages each bounded file and synchronizes its exact immutable
journal image at the captured rescue tick. The later publication uses the
same target images, checks every saved source and temporary digest again,
and preserves the precise level.dat_old backup and saved-data replacement
order. The same receipt can run on an explicit storage worker. The next
snapshot cannot overtake its predecessor; clean-stop pruning is refused while
there is a sealed receipt. An abandoned or failed journaled receipt fences
the world and keeps its durable records for recovery; unjournaled cancellation
leaves the old targets alone. Synchronous checkpoint and final flush delegate
to the same plan and owner rules. The captured rules snapshot, rather than
the later live value, becomes the persisted baseline.

StockMetadataPhaseHandoffTest compares direct and separate worker publication
over two physical checkpoints, including rule changes between capture and
write, exact level/clock/rule payloads, backup rotation and cold journal replay.
It holds the journal/target cut, interleaves an actual owned Anvil terrain
publication in the gap, checks exact ordered metadata/terrain recovery, and
exercises duplicate/overtaking receipt, clean-stop pruning, altered staged
image, abandoned sealed receipt, and unjournaled cancellation refusals.

This is a bounded prerequisite, not the native complete asynchronous saver:
the ordinary production autosave still publishes the receipt at the same call
site; other file families and the journal's unnamed/retained large-base
rollover, last-level identity, provider/refused-file retry, worker completion,
and generation-aware pruning remain unported. No extra retiring/pruning,
new file format, concurrent full-save claim, changed fallback or latency
improvement is asserted.
