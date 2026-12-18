# Extended stock item limits (Java, protocol 779)

This opt-in, clientbound-only extension of the existing four-scalar item codec adds three components from the pinned Minecraft 26.4.1 registry:

| Component | Network ID | Supported value |
| --- | ---: | --- |
| minecraft:max_stack_size | 1 | VarInt, 1–99 |
| minecraft:max_damage | 2 | Positive VarInt |
| minecraft:waxed | 121 | Unit, no payload |

The prior native 1,686-item prototype data supplies default stack sizes and durability. The supplementary native fixture establishes actual prototype presence and network IDs. In 26.4.1, the registry's item prototypes all have max_stack_size, and none have waxed. An explicitly removed max_stack_size uses the native fallback of 1. Restoring a prototype value or removing an absent default elides the patch entry. Earlier scalar values and component patch ordering keep their prior behavior.

Use ScalarItemStacks.builtin().extendedClientboundCodec() with PlayContainerPackets slot or cursor methods only. The original slotCodec() and creativeDecoder() still reject extended components. writeCreative also refuses authored extended changes before normalization. No listener or gameplay handler opts into this slice. Unrecognized registry IDs, creative_slot_lock, arbitrary text/NBT, unknown component types, and nested contents stay unsupported.

scalarLimitError is separate from the wire codec. It reports the original Calcite and vanilla scalar validation order: max-damage and stacking conflict first, then count beyond the effective maximum, then broken damageable stacks after clamping. Unbreakable or a removed damage component does not trigger that final check. The stock clientbound format represents some stacks that fail the strict checks; it does not authorize creating them. The validation method does not inspect nested components, item features, player rights, plugin events, or save depth.

## Verification

The hand-authored scenarios are in src/test/resources/calcite/wire/extended-stock-item-cases-26.4.1.tsv. The test re-creates those ordered patches independently of the reference bytes and checks:

- 56 exact clientbound bodies from official 26.4.1: slot and cursor for 28 cases, including default/removal behavior, accepted-but-strictly-invalid examples, and seven-component ordering.
- 28 matching effective-limit and strict-error projections across Java, official ItemStack.validateStrict, and original Calcite world.strict_stack.strict_error.
- Four official clientbound bodies refused by the extended allowlist (two different unsupported stock formats), and 22 creative bodies refused by the unchanged creative allowlist. Official creative packet bodies are local denial fixtures, not permission checks or commands sent to a game server.
- Additional local negative assertions for invalid scalar bounds, wrong value kinds, truncated/trailing bytes, and out-of-registry values.

tools/ExtendedStockItemVectors.java is the official fixture generator. Compile it against the pinned official server jar and bundled libraries with calcite.rig.vanilla.RegistriesProbe from the original vanilla adapter on the classpath. Run it with three paths: scenario TSV, extended registry default TSV to write, official packet TSV to write. The official server implementation jar used had SHA-256 806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f. The generator starts no game server.

For the original reference, copy tools/reference/extended_stock_item_fixture.calx into src/rig/ of an isolated Calcite checkout pinned to 2246d8100a78d9ab7784a3907e5d95fb0e051c80, with its oracle/jars/server-26.4.1.jar present. Compile with calx build --release src/rig/extended_stock_item_fixture.calx -o extended-stock-item and run ./extended-stock-item with the absolute path to the scenario TSV. These projected observations exclude the two deliberately unsupported formats. The fixtures are focused differential cases, not additional sealed end-to-end parity cases.
