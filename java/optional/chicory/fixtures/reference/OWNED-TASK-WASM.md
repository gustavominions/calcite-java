# Explicit Wasm guest task rehearsal

The same authored [WAT](../owned-task-guest.wat) runs in the original
Wasmtime endpoint and Java's pinned Chicory interpreter, exclusively in
two test executables. The isolated host offers exactly four names under
`calcite_v1`: `invocation_input`, `invocation_output`, `task_schedule`, and
`task_cancel`. There is one fixed memory page and no WASI, file,
network, plugin discovery, or external player or world state. The Java
path has no API for module bytes or a path. It runs a committed 496-byte
literal after a SHA-256 and exact import-list check:
`1a01782d6565f5824f3b4a073da1978b2a9bf89e1e7a4e33613d604300d28450`.
The existing optional eleven-import endpoint refuses this module in
preflight. No additional import or instruction is enabled there.

The explicit synthetic regional loan schedules through the real ABI,
returning the little-endian task handle. The pre-barrier task is
invisible; Configuration defers it. The same session moves from region
9 to region 22 and the normal readiness/take rules dispatch once. The
Wasm callback returns an eight-byte little-endian copy of its target
(`4294967295`, not a sign-extended 32-bit value) and its captures
(`00ff42`). The cancellation rehearsal then exercises three separate states:

- A committed task remains due when its guest stages a cancellation but
  returns a failure, since the owner discards that invocation's proposals.
- An accepted cancellation prevents dispatch immediately, even though the
  ready scan still lists the committed task until the barrier removes it.
  A duplicate cancellation, a stale handle, a wrong handle kind and a call
  outside the loan are checked separately.
- A same-session move can still cancel a provisional task in its original
  region. A guest can also schedule and cancel within a single successful
  invocation before accepting any task.

The guest uses dedicated synthetic call modes for these paths, not actual
Minecraft events, commands or live callbacks. The original side exercises the actual Wasm export
bridge, `plugin.abi_v1` dispatcher and `plugin.services.Scheduler`,
with an inert HostV1 borrowing only test lane state. The Java side
exercises the detached rehearsal owner and package-local Core loan.
Both use the same bytes and scope. Ordinary Core instances still have
no task loan; a different session handle is rejected. This does not
activate the Calcite production loader, connect to a real server or
establish arbitrary plugin or sandbox compatibility.

## Repeat

1. To regenerate the guest, use the Python `wasmtime==36.0.0` WAT
   compiler as a build tool, separate from the server runtime:

   ```sh
   python3 fixtures/regenerate.py
   git diff --exit-code -- fixtures/owned-task-guest.hex
   ```

   The fixture hex and embedded literals in the Java and Calx test are
   byte-identical. The WAT and both harnesses follow the repository's
   MIT license.

2. At upstream `2246d8100a78d9ab7784a3907e5d95fb0e051c80`, use
   Calx `0.1.0-nightly.202612162121`. Copy
   `owned_task_wasm_reference.calx` into `src/`. Use the upstream
   [pinned](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/src/plugin/wasm_sidecar.calx)
   Wasmtime **48.0.11 C API** Linux x64 library as
   `./libwasmtime.so`. This executable forbids downloading and uses
   only its literal guest. Build and run from that checkout:

   ```sh
   calx build --release src/owned_task_wasm_reference.calx -o /tmp/owned-task-reference
   /tmp/owned-task-reference > /tmp/owned-task.calx.txt
   ```

   The checked build emitted C with `calx emit-c --release --no-line`
   and compiled with the pinned Clang/LLD release flags and single-job
   ThinLTO to bound memory on the shared host.

3. Install the Java port with `mvn install`. From `optional/chicory`
   compile tests and select the separate test entry explicitly
   (normal verification runs the existing profile only):

   ```sh
   mvn test-compile dependency:build-classpath -Dmdep.outputFile=/tmp/owned-task.cp
   java -ea -cp "target/classes:target/test-classes:$(cat /tmp/owned-task.cp)" \
     calcite.plugin.ChicoryOwnedTaskFixture > /tmp/owned-task.java.txt
   diff -u /tmp/owned-task.calx.txt /tmp/owned-task.java.txt
   ```
