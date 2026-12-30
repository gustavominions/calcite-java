# trusted stock equipment observation

The existing verified ordinary player owner now supplies its real eight-slot
equipment image at the settled player barrier, after effect and level
notifications and before the world state notices. Native reference:
`server/network.calx::worn_by`, `equipment_due`, `equipment_tag`,
`equipment_input`, `observe_equipment` and the Equipment plugin barrier.
The selected hotbar supplies mainhand; the original physical equipment
supplies offhand, feet, legs, chest, head, body and saddle. Empty slots
are omitted. The comparison matches item, count and component map (not
patch transport order); unchanged final gear emits no event.

The exact admitted socket owns its revision. A first observation begins at
1, subsequent changes increment, signed maximum wraps to 1. A committed
ordinary respawn changes the already existing body generation and sends a
fresh initial image while keeping the socket revision. The active roster
temporarily omits dead/landing and configuration peers; only the existing
admitted slot lifetime can retain the revision through those periods, and
only a live PLAY body can produce data. Reconnect gets a new revision even
for the same UUID. An actual trusted Java plugin load/unload/reload changes
the local lifecycle epoch and resets prior images without resetting the
revisions; the selective reload uses the unchanged existing trust gate.

`player_equipment_changed` is an immutable, noncancellable REGION event
for the current trusted Java SPI. The fields are the established UUID
and little-endian i64 revision, initial byte, before and after unnamed
NBT compounds. Under the existing 1 MiB detached event cap, an oversized
pair falls back to a fresh initial, then to initial/unavailable with empty
compounds if its after image is still too large or unencodable. A stable
unavailable image does not retry. No native passive equipment-effect
API, numeric guest event72, guest API247, new permission, registration
authority, global ABI promotion, or inventory mutation is introduced.
The trusted Java dispatcher still invokes enabled callbacks under its
existing advisory budget and fault policy; the native hard-budget
skipped-handler machinery is not claimed or introduced.

The independent Calx witness `stock_equipment_notice_fixture.calx` uses
actual native Inventory, equipment_names, same_stack and equipment_tag,
with source-derived revision/initial transitions and raw unnamed network
NBT. Ten gear snapshots and two silence cases, sha256
`96d3ceb96d9ebaceb9f412d2bfd9b7e230602b87e08bf57eefa5b17b83cc6555`.

`StockEquipmentNoticeTcpTest` drives two real encrypted verified test
players: equal-content slot selection is silent; item count, custom-name
component and actual head hotbar swap transitions exactly match native
before/after bytes. Selective host JAR reload yields two fresh images at
continued revisions; actual ordinary kept-inventory death/respawn yields
revision 7 initial on the same connection; same-UUID peer reconnect starts
at 1. Ten native snapshots / twenty ordered immutable trusted priorities
and three healthy cold session saves; the selected slot, named stack,
moved head item, boots, shield and independent peer stone match. Synthetic
TCP proof, not official-client playability. Giant equipped stack fallback
branches are bounded by the existing SPI cap and are not claimed as a new
stock admission profile.
