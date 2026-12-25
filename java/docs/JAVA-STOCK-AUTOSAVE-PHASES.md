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

## ordinary large-journal metadata base

The same actual stock metadata receipt now uses the >8 MiB ordinary saver
boundary from native Journal.apart / begin_base. After its exact metadata
batch has synced and the prior active extent has been checked, an empty
successor with no level.dat hash becomes the journal writer, while the
previous named journal and all records are retained. Its journal number
advances by two, leaving the merge ordinal available as in native rotate.
Clean refusal to create that new file before any bytes were written selects
the existing synchronous path; ambiguous sources or incomplete replacements
fence rather than discard either history.

Later ordinary records enter the unnamed file with the new local captured
base generation. Their spatial ticks may not regress, a second pending
metadata level or base is refused, and neither clean checkpoint nor prune
can retire the held pair. Once the actual target files have published,
the exact level hash must match the held metadata batch. The owner streams
the latest union of both validated journal extents in key order to a named
replacement, retaining all keys and per-record ticks, then syncs its directory
entry before retiring the earlier files oldest first. Predecessor and later
data are both kept: this stock metadata subset is not proof that every
earlier full-save file or chunk is durable. Ordinary exact clean-drain
retirement does cover the latest local generation, after the existing
physical-file verification. No new file format is introduced.

StockLargeMetadataBaseTest builds an actual >8 MiB journal with owned
command-storage writes, stages stock metadata over its unnamed successor
and interleaves owned command and terrain writes. It checks the unchanged
earlier journal, exact named latest union and key order, old-level and
new-level cold recovery cuts, refused new-file creation with fallback, and
two consecutive accepted large generations followed by an exact clean drain.

This remains a bounded prerequisite, not a complete native asynchronous
saver: the ordinary production autosave still publishes the receipt at the
same call site. Native separate writer scheduling of all autosave file
families, background merge/whole-file retention, pre-base key forgetting
only after all-file success, provider/refused-file retry and native prune
generation/worker acknowledgements are not implemented. The conservative
stock rollover retains the entire latest union rather than claiming the
native complete full-save base. No latency improvement is asserted.
