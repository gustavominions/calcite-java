# Pinned inventory click snapshot comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`inventory_click_reference.calx` into the unchanged checkout's `src/`:

```sh
calx build --release src/inventory_click_reference.calx -o /tmp/inventory-click-reference
/tmp/inventory-click-reference
```

The fixture checks original HostBox registration, exact unnamed-NBT payload
with and without the optional `carried` stack, read-only fields, and the
temporary event inventory from `EventCall.inventory`. The fixture reproduces
the pinned loader's generation and field placement; it does not run
`PluginHost.dispatch`, a game session or a guest.

Core ABI 68–70 are exercised on that real native snapshot: size, empty and
populated slots, unsigned slot conversion, invalid bounds versus handle errors,
capability before attempted writes, and denial of a write even if capability
is granted. It also checks retained-size results and retries (135), observing
versus cancelling (75/76), and discarding the cancellation and preserving the
snapshot on negative return. The Java comparison uses a region-owned synthetic
loan, verifies native byte vectors and handle widening/wrap, rejects previous
handles on a new call, and denies these inventory operations in a default
unbound core. The scope covers only these bounded borrowed snapshots: no
player inventory service, menu state, click simulation, item validation,
virtual inventory, plugin execution, or production wiring is enabled.
