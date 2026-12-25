# Custom block entity client data

CAL-2676 original Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/world/block_entity_updates.calx`, `custom_update_tag`: an explicit
`calcite:client` saved tag is the whole update tag, including a non-compound
or an empty compound. Otherwise strip id, position, keepPacked and the
structure marker `calcite:placed` from the saved compound. The ordinary
stock block entity mapper and already-encoded delta routing do not change.

Java's existing explicitly approved saved custom block entity client view
uses this exact helper. Four source-equivalent branches pass a physical
Anvil save/read, FULL packet encode/decode and untouched original saved fields;
the existing stock block entity native FULL/delta vectors pass. This does
not add live plugin entity creation or an ABI write callback.
