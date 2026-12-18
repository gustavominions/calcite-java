# Pinned block placement callback comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`block_place_reference.calx` into the unchanged source checkout's `src/`:

```sh
calx build --release src/block_place_reference.calx -o /tmp/block-place-reference
/tmp/block-place-reference
```

The native fixture uses the actual HostBox, ABI dispatch and effect collection,
not a plugin or a running server. It checks committed priority mask via ABI 74,
unnamed 79-byte input and staged rereads via ABI 6, cancellation and observer
rules via ABI 75/76, and ABI 77 state replacement. The two printed byte vectors
are the original state (352) and a synthetic state with all 32 bits set. Wire
validation accepts all `TAG_Int` bits, including `0xffffffff`; **this does not
make that value an allowable live Minecraft state**. Live registry, obstruction,
survival, inventory and special block rules remain the simulator's responsibility.
The fixture also distinguishes bad layout (truncated/trailing), wrong NBT type
and empty required value; unknown fields; and known read-only fields.

The Java scheduler test exercises owner, live player, priority and token checks
using an already committed plan supplied to the rehearsal. It compares exact
bytes and statuses, rejects observer writes, verifies negative-return rollback,
and keeps cancellation and the state proposal separate. The raw test probes
are capped at 64 bytes each. No listeners are installed, no plugin is executed,
and no placement, inventory update or packet is produced.
