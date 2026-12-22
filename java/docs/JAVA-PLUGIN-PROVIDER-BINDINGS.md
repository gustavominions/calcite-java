# Optional plugin bindings

`CalciteV1EndpointSession.Services` accepts optional registry, provider and custom
event hosts. Pass the same instances to sessions belonging to one owner-thread
plugin host. The existing constructors leave these bindings disabled. The host
still supplies the ABI feature and capability gates for each plugin.

## Registry

`CalciteV1Registry` appends custom data entries after a host-supplied, complete
stock ID table. `builtinData()` supplies the fixed recipe type, potion,
attribute, game event and villager profession tables. Other supported data
registries require an authoritative table from the host. Definitions are
bounded unnamed-root NBT compounds. Entries are staged during load and become
visible only after a successful callback. A failed load discards them. The
host can freeze registration when loading ends.

Typed blocks, items, entities, fluids and other typed registries are excluded.
Block state numbering, world persistence, client synchronization and registry
remapping are unbound. These data entries alone do not provide the complete
`custom_registries` feature.

## Providers

`CalciteV1Providers` stages the exclusive permissions replacement claim. The
highest priority wins, with the earliest successful load breaking ties. The
host can specify an operator override. `permissions(override, invoker)` bridges
to `CalciteV1PermissionService` using the ABI's operation, player and UTF-8 node
input. The supplied invoker must enter the selected plugin in an authorized
region invocation and return its status and output. A fault, missing result or
negative status denies the check. A successful but unrecognized answer, or a
recursive permission check, leaves the decision to the node default. Other provider kinds and continuation calls are
unbound, so this is not a complete `providers` feature.

If the elected provider is disabled after faults, the host does not immediately
promote a lower-priority claimant. Registered nodes and namespaces open to
players or lower-level operators require operator level 4; nodes registered
for nobody remain closed. The permission version changes so hosts can refresh
their command trees. A successful new claim or an explicit owner reselection
of a surviving claim restores normal checks. Graceful unloads and losing a
standby do not trigger this rule. An embedding host can explicitly construct
`CalciteV1Providers(true)` to retain node defaults on loss; the default is
false. The stock launcher does not negotiate this optional provider binding.

## Event flags

During a live region, global or net event, trusted Java handlers can call
`core.eventFlags(token, memory, out)` for a little-endian 32-bit mask:
1 means cancellation is allowed, 2 means at least one field is writable,
and 4 means the event is currently cancelled. Observer handlers may see 4
but cannot change the event. Flags reflect the current callback, including
fixed block rewards, custom fields and console-command permission. A valid
read-only event returns zero unless already cancelled. Loads, tasks and
other non-event calls return a negative status, not a zero mask. Reading
does not change the current decision. This binding does not advertise the
ABI 1.17 `event_flags` native slot or Wasm import.

## Configuration connection info

During a direct online configuration resource-pack callback, a trusted Java
plugin can read `core.connectionInfo(token, connection, memory, pointer, capacity)`.
Use the event handle or the current-connection alias. The network NBT compound
includes `host` (the connection destination) and `typed_host` (the original
host from the handshake, or the destination if absent). It never includes
the raw query or markers. This is a NET callback loan, not a connection
directory for region/global calls or a protocol-translation API. Binary ABI
slot 212 remains unavailable.

## Storage workers

An admitted Java `CalciteV1StorageSession.Worker` can call
`host.storageCurrentHandle(token, memory, out)` during **each** storage
operation. This writes the exact unsigned 64-bit handle from the current
`open`, little-endian. It is not the provider claim handle. The loan expires
when the callback returns; reopening uses the new store handle. The same
feature and capability as `storage_file_read` are required. This is the Java
worker binding, not a filesystem grant, native host-table slot or Wasm import.
Binary guests requiring ABI 1.7 still cannot negotiate it.

## Custom events

`CalciteV1CustomEvents.Host` publishes definitions and subscriptions after a
successful load. Its optional router must perform synchronous, authorized
subscriber invocations and report their statuses. Without a router, firing is
denied. The host must provide safe nested service loans for routed calls; the
ordinary endpoint services permit one active loan at a time. Closing a session
retires its definitions and subscriptions. A custom `Place` field requires a
world string, a three-double `pos` and, if present, a two-float `rotation`.
The same shape is checked in lists and before a subscriber can replace the field.

## Wasm backend

The optional Chicory module exposes `ChicoryEndpoint.module(id, bytes)` as a
`CalciteV1PluginRuntime.Factory`. The shared runtime performs admission before
opening the factory. The backend uses the metered interpreter and bounded
memory profile. Native dynamic libraries and the native host-table ABI remain
unavailable in this backend.
