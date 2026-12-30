# Local plugin data: independent durable writers

Native `src/server/saving.calx` has `WRITERS = 8`. Its `file_key`,
`write_all`, and `start_writers` give each file a single ordered lane,
distribute independent lanes round-robin across up to eight threads, wait for
all actual writes, and retain successes/refusals in original input order.
`Save.Plugin` uses the plugin file key; `write_plugin_file` removes the
empty file and otherwise uses the durable replace path. Native
`src/plugin/storage.calx` distinguishes the dirty file and its physical
receipt. This source behavior is part of the asynchronous saver changes,
including CAL-3049 / #1748 and the independent saver changes; not an
implementation of the native external-provider journal.

The existing trusted local JVM host owns one fixed CJP1 file per loaded
trusted plugin. At its actual synchronous `PluginHost.flush` boundary the
dirty stores are immutable under the same host monitor. Distinct physically
identified directories and distinct existing file identities now write on
the bounded native-shaped eight lanes. A missing file has its own private
target. Unknown identities, existing hard-link aliases, and changed
directory before-images use the conservative serial path; the captured
directory/ancestor identity is also checked before physical publication and
deletion. No guest invocation, new plugin admission, SQL, arbitrary path,
provider authorization or journal operation is performed on these lanes.
Single/empty checkpoints and unload/close callback ordering retain the
existing serial path. All accepted lanes finish even if the waiting owner is
interrupted; failures are returned in the existing loaded order. Existing
file digest checks, atomic replacement, directory fences and local deletion
intent remain mandatory. Unhandled runtime errors are surfaced after
accepted lanes finish, not silently lost.

Actual Linux local tests exercise ten trusted ServiceLoader plugins writing
ten 262,144-byte records (2,621,440 payload bytes per flush). JFR observed
eight writer threads, 20 physical file-write and 20 physical force events.
Each CJP1 file is checked against its exact independently encoded bytes and
cold opened through both the file decoder and trusted host. An altered live
file and malformed existing deletion intent cause two ordered failures on
the independent parallel lanes while all eight healthy suffix/other owners
finish. Both damaged sources remain exact; repair retries only remaining
dirty owners. Substituted physical directory and altered file additionally
cause ordered conservative refusals, retaining foreign and prior bytes.
Interrupted owner waits for all files and retains its interrupt. Empty
record removal uses the original durable tombstone path. An actual
pre-existing hard-link alias takes the original serial atomic replacement,
with physical FileForce events and no parallel lane.

Scoped fresh-JVM unprofiled A/B/B/A/A/B on the same shared Linux tmpfs and
JDK 21, four available processors, 5 warmup + 15 measured flushes/fork,
same ten physical records and exact final files: baseline medians
19.148/16.853/15.824 ms; parallel medians 8.373/16.083/9.491 ms.
Median of fork medians 16.853 -> 9.491 ms (1.78x, 43.7% lower); each paired
fork favored B, with notable shared-host noise. This is a local Java
physical checkpoint comparison, not Calx server TPS or a disk benchmark;
no whole-server speed claim. The CJP1 format remains Java-only, so there is
no native byte-format parity claim or newly executed native binary here.
Native full asynchronous saver/guest store, journal sharing, provider
admission, and general live independent file saver remain partial.

Focused test: `calcite.plugin.PluginDataWriterLanesTest`.
