# Ordinary owed-file generation custody

Native Saving.flush_aside hands a base to the journal, then landed uses the actual file outcomes and the owed-file set when deciding end_base(saved). An incomplete file family cannot authorize release of a full save. This change adds the corresponding typed custody for the four ordinary deferred files already supported by Java.

The real level.dat, scheduled events, random sequences and stopwatch retry owners now retain an opaque journal-owner token following their existing exact source proof. The token owns the intended bytes, first record generation and current record generation. The newest physically prepared journal append supersedes only that family's prior token. A failed or deferred publication keeps its token; a successful physical writer returns the exact image which the journal owner verifies against the current token, file and journal before acknowledging that family. Superseded, foreign-family and already acknowledged tokens are refused. The original source, lease, shape, retry timing and force requirements remain in place.

Re-naming an existing held base is not an all-files acknowledgment: the exact checked ordered union is retained unchanged. The unnamed-base retry refusal for ancillary files is unchanged; they retry only after the accepted level can re-name that union. Ordinary compaction likewise retains records, while the actual full-save checkpoint, base/prune and streamed-drain paths cannot release records with an outstanding typed file debt. The in-memory token is not a new on-disk format: ordinary exact cold journal recovery remains the owner after process exit.

## Evidence

The new actual four-family case in StockLevelPendingRetryTest creates a >8 MiB journal using real command saved-data records. It retains three failed file moves and an independently failed physical level pair, holds the earlier and unnamed journals, supersedes level at generation 1, and refuses ancillary retries while held. Level success re-names the exact ordered union, leaving three file debts. A younger schedule supersedes generation 0 with generation 1 while physically refused again. RNG, watch and schedule then acknowledge 3→2→1→0 debts independently; full physical checkpoint/prune and a fresh cold opening succeed. Three superseded, foreign-family and accepted-token controls are refused.

The pinned native ordinary_owed_generation_fixture.calx feeds the six actual Java handed snapshots into the real native Save.Data owner. Two full base calls with a physical directory obstruction retain all six durable handed rows and three owed files; removing the obstruction allows catch-up, exact decoded latest envelopes and a third full base with zero owed files. This is a native physical refusal witness, not an assertion of identical Java/native compressed bytes or a combined cross-family aside implementation.

The actual selected four-file Java owner remains bounded. Other save families, arbitrary files, synchronous healthy row grouping, providers, parallel multi-owner capture/barriers, general native aside orchestration and full-server parity are not claimed. The current retained-union implementation does not prune earlier records merely because all four debts clear; the existing verified full-drain owner must still succeed.

[Run evidence](evidence/ordinary-owed-generation.txt).
