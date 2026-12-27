# Native typed client debug metadata (CAL-3047 / CAL-1424)

The native `ServerboundCustomPayload.read` distinguishes
`minecraft:mod_list` from the unknown-channel 32,767-byte raw payload
limit: it first reads a typed `ModListPayload`, rewinds and retains the
exact consumed bytes. The field ceilings are 8,192 module entries, 32
properties per module, 256/64 UTF-16 units for their identifiers and 128
for a property value. The existing Java connection already has those
field bounds and the native cumulative property and UTF-16 storage
quotas, but its outer raw codec used the unknown-channel ceiling for
typed debug metadata too.

The existing verified cohort's initial CONFIG About owner and live
authenticated transport's existing `ModListReceiver` now distinguish
typed metadata above the old raw ceiling. Before a larger payload is
admitted, its whole field structure and consumption are checked. The
existing socket/body ceilings remain 128 KiB for initial CONFIG and
65,545 bytes for the ordinary live Play exception; the existing
reloading Play transcript's smaller ingress restriction is unchanged.
A direct authenticated active registry-reconfiguration transport
uses the same bounded typed owner. Default/standalone raw readers,
other channels, callback registration, old raw callback size,
authentication, tick scheduling and cumulative debug-state quotas are
unchanged. In particular a large typed About does **not** newly reach a
registered raw plugin callback. Small registered callbacks still
precede the original state append; malformed typed rows cannot enter
the large typed path. No broader packet budget or plugin authority is
implied.

## Evidence

`tools/reference/reproduce-native-mod-list-bounds.sh` compiles a
small isolated fixture with native source hashes checked at
`0a957126`: the exact typed `@wire` declarations and generated bounds,
`ServerboundCustomPayload` read/write, used native Reader/Writer
methods, Identifier and ClientDebugInfo. This does not build the game
server or alter the native transport. The pinned compiler
`34c6db6258fa` produced the following native payload and complete packet
results (the Java test asserts both SHA-256 values, not just length):

| Fixture | Payload bytes | Packet bytes | Native packet SHA-256 |
| --- | ---: | ---: | --- |
| PLAY ordinary synthetic module metadata | 58,289 | 58,309 | `7ec4a556477cb6492a017920fc1bcc56d5f49f6e6ae721443642448bd2b6dc45` |
| CONFIG ordinary synthetic module metadata | 108,618 | 108,638 | `3acdfe1f7183c1657be327911da72a77f6e5074d0a4671e5b391463646449539` |
| CONFIG 8,192 distinct empty property lists | 121,772 | 121,792 | `04c72e9085fb4dc3aeaa81aa12240c72afccfdd02aa9b3d97fa24c3cd0442f76` |

The two native state appends reject a later duplicate property with the
same retained value/message. Java's local codec fixture matches all
three payload and packet hashes, and refuses larger-than-existing
transport ceilings, a count above 8,192, incomplete and trailing
bytes, ordinary other-channel payloads above the old raw cap, and a
large payload through the default receiver. These are bounded local
metadata fixtures, not a server capacity or throughput benchmark.

Real encrypted initial CONFIG positive and duplicate paths passed with
the live owner queue; both full login/registry reload cases passed,
including accepting the larger ordinary typed metadata in a fresh
authenticated registry epoch. The actual two-peer Play fixture
accepted the 58,289-byte metadata, preserved its earlier ordinary
movement, withheld the oversized raw callback, then invoked the small
registered callback before refusing a duplicate property from the
retained list. The separate peer and later reconnect remained
independent. Existing brand/debug/registry/frame-header regressions
passed (seven focused suites total). Native larger-than-current Java
transport ceilings, standalone immediate compatibility, the broader
native global read-vs-tick/plugin reload architecture and full callback
behavior beyond the existing raw cap remain outside this source slice.
