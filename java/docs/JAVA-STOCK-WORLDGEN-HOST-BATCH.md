# stock worldgen host batch

This ports the device-independent host layout in Calx `gpu/helper.calx`
at `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (#1644). It does
not port the OpenCL driver or execute a GPU kernel.

Only an independently constructed `NativeWorldgenPlan.stock` produces
this layout. Reading even an identical serialized plan cannot produce
a batch. Slot zero holds signed little-endian chunk X/Z pairs. Constant,
once-per-plan and per-chunk buffers follow the translated indices;
empty buffers occupy four bytes and per-chunk extents use the plan's
maximum batch capacity, not the current request length. A separate
64-word-per-slot sums buffer is kept outside the pass argument range.
The model records which nonempty constants would be sent again and
which once passes would be rerun; it does not allocate device scratch.
It computes capacity in long bytes and rejects a bad count or stride.

In the first run the input is reversed into the highest slots. For each
slice, only per-chunk passes run in the original order, with their exact
argument slots, X extent and Y offset/count. The sums pass covers just
the high slots. The second layout stages positions at zero in forward
order. The pure CPU checker in `NoiseTerrain.checkStockBatch` computes
fresh corner-only or full results in both slot orders, accumulating the
same 64 interleaved unsigned 32-bit sums as the native host and matching
them by original request position. It returns a diagnostic only; it is
not reachable from the server's terrain-generation or helper input path.
The CPU simulator evaluates whole cuts; it does not simulate the
individual OpenCL kernels or their timing.

## evidence

`NativeWorldgenBatchTest` checks 2,486 host trace rows for the seven
stock presets, including 477 scheduled launches at slice sizes 0
(native clamp to 1), 2 and 7 for a three-chunk batch. Independent source
inputs are the previously captured native stock translated-plan fixture
and all 140,664 packed fill words previously consumed by native Calx.
The lightweight Calx witness uses the original `turned`, `sums_of`
and `as_before` function bodies; allocation and work-loop dimensions
are a device-free projection, not a recording of real dispatches.

There are 1,792 exact lane words for 14 full outputs and their 14
corner prefixes. Additional three-position CPU checks across the
same seven presets exercise both output shapes. Together these
checks cover 84 CPU batch traversals and 906,390 generated words;
a clipped duplicate-position check is extra. Separate controls keep
a changed middle row distinct, check extremes of the valid count
and reject a decoded plan, wrong stride or invalid slice. This is
a result-consistency check, not a replacement for exact native frame
comparison. Existing stock plan/graph/encoding tests remain unchanged.

Reproduce with JDK 21 and a Calx compiler on the normal toolchain PATH:

```sh
java -cp "$cp" calcite.world.NativeWorldgenBatchTest --receipts /tmp/stock-fills.bin
python3 java/tools/reference/reproduce-stock-host-batch.py "$native_src" "$calx" /tmp/stock-fills.bin > /tmp/host.tsv
java -cp "$cp" calcite.world.NativeWorldgenBatchTest /tmp/host.tsv
```

The receipts must hash to
`a54e988792a9f79ad076185cdb3dd9773e1e9d1374f92d33d16224930b857411`;
the uncompressed host trace hashes to
`5c98c89efd608775da24eef3500aec28b98b3c151827595f3d48994341e61056`.
No GPU, live helper, driver initialization, failure recovery, GPU/CPU
speedup or whole-server parity is evidenced by this test.
