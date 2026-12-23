# upstream port checkpoint

Reference window: `6bfff64aa4dc04927f29af773d36a139e0f3042b..19e1adf0a81cc417912f7ee7e5d18f5f9ff448d4`.

The preceding sealed inventory was 85,976/85,976 against Calx on revision
`21d0fc84568e90651b4e26a4c3794ec04389f323` (Linux and Windows). This is not
a proof of the current native source or live server outside that inventory.

The new window contains 153 commits: 132 touching native non-test source,
10 touching native tests but no native non-test source, and 11 touching only
other paths. It changes 960 distinct paths, 447 under src (250 in src/test).
The non-test source count is 197; it includes directory, service and rig
modules and is not a count of Java files to implement.

See [the commit ledger](upstream-19e1ad-commits.tsv) for the frozen window.
`covered` means the specified native changes have a Java counterpart and
focused regressions; `partial` records the tested scope, not full source parity;
`review` means no conclusion from this audit, not necessarily missing code.
Do not infer a server-wide percentage from commit counts.

Stock item profile footprint (JDK 21 retained indexing structures, excluding
component payloads): 483,312 to 119,408 bytes, 75.29% less. All 207,378
component lookups over 1,686 items match the original; 463 non-identity
profiles are shared. No whole-server memory or TPS result is implied.

Equipment attribute hot path: 250,000 mixed stock lookups per fork, A/B/B/A/A/B,
four warmups and nine samples. Median 74.473 to 25.728 ms (2.90x);
884.8 to 19.2 bytes allocated per lookup (97.83% less). Same checksum
and 540,721 bit-exact numeric/list comparisons. Not a whole-server TPS claim.
