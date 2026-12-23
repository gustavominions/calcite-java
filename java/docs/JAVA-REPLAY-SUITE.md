# Replay and isolated TCP fixture reporting

The two source profiles are `baseline` (2246d810) and `faf2c24c`.
Each requires its own matching upstream checkout and native release adapter
receipt. Both use the same sealed 85,976-case corpus. A report from one
revision cannot supply evidence for the other.

After preparing the compiled classes and matching adapters, run the existing
`parity_inventory.py` commands with `--reference baseline` or
`--reference faf2c24c` and `--record-replay-inputs`. To validate and summarize
both sets of reports, use

```sh
python3 tools/compare_reference_replays.py \
  --baseline-upstream "$BASELINE_CHECKOUT" --baseline-report baseline.json.gz \
  --synced-upstream "$SYNCED_CHECKOUT" --synced-report synced.json.gz
```

Each report option accepts multiple paths. The existing cross-platform
merger validates each profile independently, including case accounting and
native receipts. The output retains separate native and Vanilla axes and
reports whether Java inputs and shared-platform runtime options agree.
`--gate native-full` and `--gate vanilla-full` require full matches on the
respective axis for both profiles. Matching the sealed corpus does not
establish complete server parity. Platform-specific coverage still needs the
appropriate native platform reports.

The isolated TCP runner uses previously compiled production and test classes
and never builds them itself.

```sh
python3 tools/replay_e2e_suite.py \
  --classes target/jdk-build/classes --classes target/jdk-build/test-classes \
  --registry-snapshot "$LOCAL_REGISTRY_EXPORT" --report e2e.json
```

The runner invokes the existing standalone fixture classes for login and
configuration, bounded Play and failure cleanup, reconnect, saved admission,
liveness and cold restart. Select individual fixtures with repeated
`--case` arguments. Exit 77 and an absent registry setting are reported as
skips, and any skip, failure, timeout or launch error makes the suite exit
nonzero. A zero exit status is not enough: the fixture's last stdout line
must be `ok`, emitted only after its assertions and cleanup. Diagnostic stderr
is preserved separately in the output tail. The report fingerprints the compiled directories and configured
registry export. The fixture classes validate the registry export where
required. The output tail contains each fixture's own diagnostics.

These tests use loopback sockets and injected fixture authorities. They do
not verify public authentication, a production listener, arbitrary gameplay
or a full native server session. The cold-restart fixture starts independent
JVMs and checks saved state. To additionally compare the resulting region
reads against a pinned native adapter, use
`tools/reference/verify-stop-restart.py` with its required arguments and
`--reference baseline` or `--reference faf2c24c`. This checks the region
reader against the Java-written files, without running native Play.

The standalone Java build also checks test entry points with the JDK parser.
An early return on the default suite path must follow `System.out.println("ok")`
(or an explicit `StandaloneSkip.missing(...)` exit 77 for an entirely skipped
fixture). Explicit nonempty argument submodes, nested callbacks, and test fixture
source in string literals are not default-suite returns.
