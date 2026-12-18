# Detached NBT and SNBT inspection

The `nbt` comparison adapter reads named-free binary NBT or typed SNBT and returns
canonical SNBT, network bytes, and file-form bytes. It shares the Java NBT value
types but has its own bounded offline parser. The server's network and saved-world
NBT codec still has depth 64 and retains the same byte, tag and collection caps.
The inspector is not a live packet or world-read path, and its JVM never starts a
Minecraft server.

The standalone profile matches original Calcite's deterministic depth 512;
binary input inspects the first tag, as the original probe does. File encoding
uses the same empty-string fallback for an overlong modified-UTF-8 field; network
encoding instead reports failure. This is inspection behavior, not permission to
rewrite user files. The profile limits binary input/output to 8 MiB and SNBT to
one million characters, with a 65,536 node budget. General equivalence for
unbounded or out-of-corpus malformed inputs is not claimed.

At Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`:
- **90/90** published inputs match an executed original native adapter.
- **86/90** match the sealed Vanilla hashes. The four differences are compound and
  list SNBT at depths 513 and 514. Original Calcite deterministically rejects
  them; the Vanilla parser's result depends on JVM stack and warm-up state.
  See the pinned upstream `rig/differences/snbt-depth.md`.
- An independent offline official 26.4.1 execution also reproduced that
  variability: the default Java 25 process overflowed on compound depths 511,
  512, and 513; its results were 87/90 against its own sealed recording and
  84/90 against original Calcite. The official rerun does not replace sealed hashes.

`tools/parity_inventory.py` can annotate a documented mismatch only when the
expected Vanilla and observed native digests are exact and the executed native
rig is verified. These remain mismatches and do not pass a Vanilla gate.
Run `./build.sh test` to check selected exact hashes, write fallback, deterministic
depth limits and unchanged live packet and file behavior. With the pinned
upstream checkout and build receipt, use
`tools/parity_inventory.py --probe nbt --gate native-slice` to replay all 90.
