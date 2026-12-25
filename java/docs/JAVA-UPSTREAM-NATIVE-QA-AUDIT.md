# Native QA and release-harness review

Source: original Calcite `6dcf75e..0a957126`, exact 112-commit ledger.
The following 15 source-control changes were reviewed through their
actual changed-file patches, not only their titles. Their original
native files are already present in the synchronized native tree. This
table does not claim equivalent Java QA execution or new server features.
Java equivalents require owner-specific coverage after the functional port.

| Upstream | Actual changed contract | Java status |
|---|---|---|
| #1757 | Wait for asynchronous journal save/stop answers, with bounded test wait and share fixture adjustments. | Native test harness; no equivalent periodic journal-only share owner. |
| #1758 | Seeded subset of native crash permutations on Windows, all on Linux, reproducible seed override. | Platform test-runner selection, not Java storage behavior; Java Windows receipt still required. |
| #1762 | Accept equivalent stopped-call diagnostic wording in native test. | Host error words ported separately, native shared wall/CPU budget remains absent. |
| #1778 | Remove redundant waits in proxy test polling; keep existing completion checks. | Native test timing, no production Java network change. |
| #1657 | Include native Windows debug symbol files and improve stack assertions. | Native build artifact only; not a Java stack-trace or Windows validation receipt. |
| #1783 | Additional native hot-instance handover packet-view test. | Underlying native cross-process hot adoption not implemented. |
| #1803 | Compare logical saved NBT rather than incidental raw layout and adjust slow fixture budgets. | Native fixture-specific; Java tested saved owner comparisons separately, no runtime budget change. |
| #1813 | Wait for prior full-save acknowledgement before activating the fixture's disk failure. | Java current stock saves synchronous; actual ordinary physical refusal receipts available, native asynchronous probe mechanism absent. |
| #1820 | Canonicalize per-tick packet/chunk comparison and saved world ordering in random tick fixture. | Native test comparison strategy; fresh cross-run Java comparison still required. |
| #1822 | Synchronize native directory service test requests and connection cleanup. | Native directory-service owner absent from Java. |
| #1823 | Per-recording failure containment, killed-server result rejection, malformed tape errors, robust clock matching. | Native runner/benchmark adaptation; Java replay/benchmark handling needs a separate exact audit. No performance equivalence established. |
| #1825 | Correct origin attribution expectation in native plugin mining-view test. | Java equivalent plugin view event unavailable; not a completed feature. |
| #1831 | Recheck current PR labels before native CI passes so required jobs cannot be omitted. | Native workflows retained; separate Java workflow does not acquire coverage merely by source merge. |
| #1847 | Longer wait for slow debug native deep-sleep fixture. | Java deep-sleep external process lifecycle absent. |
| #1836 | Native release branch selection, exact compiler pin, release/manual packaging, workflow and Docker promotion tests. | Native release workflow synced; Java release pipeline and validation remain separate. No release was triggered by this audit. |

The 15 rows use `audited_native_qa` in the machine-readable ledger.
They are reviewed QA/release work only, not implemented or validated
Java functional port increments. Existing test failures are not hidden
or waived, and no authorization or production timeout is changed.

Three mixed-path commits were also inspected in their actual patches:
#1774 changes proxy fixture completion and an inline test comment;
#1812 changes native inline tests, fixture clocks, allocator test mock,
forced generation diagnostics, and local crash-report ignore; #1854
changes native loader tests to deterministic clocks and response
assertions. These are separately categorized as audited native QA,
despite their source-directory paths. No production Java authority,
network or budget behavior is inferred from those changes.
