# Ordinary journal replay across the missing-primary level rename

Source: upstream #1751 (CAL-3121), merge
`0eab04c6e6b90891d26bc0de7091c9dc359715b5`, current
`src/storage/rescue.calx::check_level`. Native checks the primary first, then the
previous level when the primary is gone or damaged. A readable different world
is not a reason to use the previous file.

This is a narrowly supported subset on the Java stock Anvil path at
`05356a51`: when the primary is genuinely absent, an ordinary format-2
journal with an exact existing level hash may recover against the current,
valid, regular `level.dat_old` **only when the plan also holds a valid current
pending `level.dat` write**. The backup is not renamed or overwritten; the
existing staged/forced replay publishes the exact journal bytes, retains
before-images in the marked recovery, checks the reopened records, and uses
the existing durable archive protocol. The same identity selection is used by
offline preview, private-copy apply, unmarked startup and marked-attempt resume.
The normal primary path still invokes the original metadata migration preflight.
Missing is distinguished by a NoSuchFileException during the metadata lookup;
an existing but unreadable, linked or nonregular file is not a missing file.

This does not automatically restore a backup without a pending journal level
write, use timestamps as identity, attempt retries for transient file sharing,
repair an existing corrupt primary, accept an incompatible level, or support
provider/hot-restart recovery. A readable foreign primary still takes precedence
over a matching previous image. Explicit previous-level recovery remains
available separately. An active retirement marker (including its part) with a
missing primary is refused before the retirement protocol can move or delete
the logs. Both the marker and journal are retained for explicit inspection.

`RescueLevelReplacementCutTest` emulates the exact missing-primary cut in a
disposable actual stock save with a valid prior level, complete replacement
level and updated Anvil record. Actual startup tests both unmarked and already
marked attempts, checks the journal archive and exact physical before-image,
then starts again without changing the completed region. Offline preview and
apply verify one pending level file, one terrain edit, exact reopened raw
records and unchanged source. Seven refusal cases cover foreign primary,
unknown previous level, missing pending level, corrupt and directory primaries,
damaged and linked previous files. The pending retirement refusal retains both
marker and journal. An additional compressed-body corruption fixture (related
to upstream #1761 CAL-3141) confirms that an unrelated already-damaged neighbor
keeps its exact bytes and timestamp while the valid target is recovered;
damaged region headers remain outside this path.

Validation at JDK 21: original startup and offline preview each fail with
NoSuchFileException on the missing primary; the overlay passes the whole
targeted test. Nine existing suites also pass: RescueJournalPlanTest,
StockRescueReplayTest, NativeRecoveryAttemptTest, JavaRecoveryMarkTest,
RescueRetirementTest, OfflinePreviousLevelTest, RescueSaverHistoryTest,
SavedWorldStartTest, RecoveryRenameRetryTest. The first two need the original
test resources directory on the classpath. These are local controlled save
fixtures, not a claim of native Windows fault parity, full journal recovery,
live throughput, or full source-port parity.
