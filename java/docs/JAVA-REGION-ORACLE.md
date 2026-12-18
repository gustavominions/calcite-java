# Anvil region compatibility oracle

The Java framed adapter implements every operation in the pinned
`region` v1 probe: raw fixture and external-sidecar installation,
open/read/write/clear/has/close, exact diagnostic levels and messages,
exception classes, byte-for-byte folder snapshots and timestamp
normalization. Cases exercise first-fit sector reuse, oversized payloads,
valid GZIP/Deflate/Stored/LZ4, broken compression bytes and damaged headers.

The fixture path runs the actual Java Anvil sector writer but enables
the reference implementation's corruption-handling behavior **only**
inside each probe's disposable directory. Ordinary production
`open`/`openReadOnly` and the explicit saved-world write plan still use
strict validation: damaged sector allocations cannot be mutated and
ordinary close does not repair the input. LZ4 prematurely ended streams
return an EOF error, distinct from corrupt data; both are refused.

All **6/6** pinned published Mojang goldens and **6/6** receipt-verified
original Calx results matched, with no differences. Native source
is pinned to `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.

From `java/`:

```bash
./build.sh test
python3 tools/parity_inventory.py --upstream PINNED_UPSTREAM \
  --classes target/jdk-build/classes --native-adapter CALX_RIG \
  --native-receipt CALX_RIG_RECEIPT --probe region --native-probe region \
  --gate native-slice --report region-parity.json
```

This verifies the region format and fixture diagnostics, not crash
atomicity or broader server parity.
