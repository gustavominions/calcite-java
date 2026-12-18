# In-memory ABI endpoint lifecycle

`CalciteV1EndpointSession` wraps trusted, supplied Java hooks in a global
`calcite_v1` core loan. Load builds its registration plan and target map
as proposals. Only a nonnegative return publishes them. Ordinary calls
borrow the published target map and cannot replace it or the registrations.
Their nonnegative output and diagnostic logs can be inspected by the owner;
a negative return discards output and preserves the committed load state.

Each invocation has its own token and closes before returning. The session
rejects wrong-thread use, re-entry and invalid phase transitions. It
normalizes an absent or unsupported unload to success and retires the
session after unload. Explicit close revokes it without invoking a hook.
A throwing hook retires the session and propagates the failure. These are
trusted in-memory hooks; the class does not mount an artifact, provide an
interpreter, attach regions or the server, persist state, or enforce
runtime execution budgets.

## Scope of comparison

The test reads the checked reference expectations from
[`scratch_target_reference.calx`](../optional/chicory/fixtures/reference/scratch_target_reference.calx):
load returns 7 and publishes `01000100`; two ordinary calls return the
same `000100` slice; unsupported unload normalizes to 0. Trusted Java
hooks use the same core import sequence and retained-result retry. The
test also exercises a staged registration, rejected load, negative call,
owner checks, expired loans and retirement. These are Java lifecycle
mock checks: they do not run the Wasm fixture or rebuild the original
HostBox. The optional endpoint remains unchanged.
