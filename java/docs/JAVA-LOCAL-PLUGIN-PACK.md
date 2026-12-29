# explicit local plugin pack

A validated existing local ZIP can be attached to the ordinary online server:

`--play --world WORLD --assets ASSETS --host 127.0.0.1 --port 25565 --local-plugin-pack PACK.zip --local-plugin-pack-sha1 SHA1`

Both options are mandatory together; the pin is the canonical lowercase
40-character SHA-1. The operator can supply the SHA returned by the existing
`--pack-resource-folder` command. Only numeric 127.0.0.1 and ::1 with a fixed
nonzero port are admitted on this CLI. Recording and a configured
`resource-pack` URL are refused, rather than replacing the established
operator offer. The preexisting no-local-pack settings and protocol behavior
are unchanged.

This gives the local pack an actual owner in OnlineServer. It validates
the ZIP/root metadata/250 MiB cap and hashes the artifact through the
existing bounded ResourcePackDownloads owner before listener bind. If the
hash differs, it refuses the start. It binds only to the listener whose
numeric address and port gave it the URL, before any connection is
admitted. The same game listener serves the exact hash-named ZIP; no
arbitrary file path, automatic upload, external fetch, remote server
address, or authentication change is introduced.

Native reference: upstream 0a957126
`src/server/plugin_resource_pack.calx` pack_id/name and
`src/server/network.calx` publish_plugin_assets/plugin_asset_url.
The local owner uses the native plugin-assets UUID
`6eaa18f6-0f93-30a9-bb5a-f3979f07952b` and hash-address
`http://127.0.0.1:PORT/SHA1.zip` (bracketed IPv6 equivalent).
The offer is optional and has no prompt. This bounded Java owner uses the
existing Configuration resource-pack task. The bounded local registry
refresh also supports the native Play pop/push order for stock artifacts.

Actual clean local holder successors retain the same configured ZIP and
pin. A new process revalidates the same artifact; its content address,
pack UUID and URL are unchanged. Changes to the artifact, including a
different valid ZIP, make the successor fail closed before listening.
This is cold process restart retention, not hot connected-client adoption.

Tests:
- `LocalPluginPackRestartTest`: actual ServerMain `--play-supervised`,
  inherited console restart/stop, two distinct child PIDs, exact same
  loopback GET/HEAD bytes and unknown hash 404 in each generation, original
  mtime+bytes unchanged, locked world physically reopened. A second
  holder attempts restart after a valid different local ZIP replacement;
  the successor fails its SHA pin before binding. Existing configured
  vanilla resource-pack URL is refused before listening.
- `StockLocalPackConfigurationTcpTest`: real encrypted verified stock
  cohort, existing configuration owner, exact native UUID/URL/SHA-1 and
  optional wire fields, actual HTTP GET on the same listener, optional
  decline completes the existing admission and player saves normally.
  Refuses zero/non-loopback/unresolved address, wrong pin, wrong listener,
  unbound offer and duplicate binding.

## Connected local stock refresh

For a held existing loopback stock server, add either
`--next-local-plugin-pack NEW.zip --next-local-plugin-pack-sha1 NEW_SHA1`
or `--remove-local-plugin-pack` to the original pinned pack options. The
operator explicitly enters `refresh-registry` on local stdin. No client
chooses a file or URL. The existing owner validates the old SHA and stages
the new ZIP/SHA before serving; bad pins and changed staged files never
publish. The owner commits once at the complete verified roster cut; new
connections wait until that roster exits Configuration and then receive the
actual current optional offer. Each old listener receives the new Login,
a specific old UUID pop (not remove-all), and optional replacement push
before difficulty/abilities. Removal emits no push. The old URL is retired.
The player's phase, entity, and inventory remain on the old verified session.

This is an in-process stock listener replacement, not native hot
restart/socket handoff. For a clean same-holder restart after a committed
local refresh, the next child serves the exact published ZIP under its pinned
hash, independent of the original ZIP/folder/entries. A committed removal
keeps the existing responder empty (HTTP 404; no offer). The holder consumes
the one-shot change only after an ordinary clean restart; it does not restore
peer state, carry a failed or staged update, or persist assets across separate
holder invocations. Unchanged startup packs must still match their original pin.

`StockLocalPackRefreshTcpTest` exercises real encrypted play, same listener
HTTP downloads, changed and removed artifacts, wrong SHA/stale candidate
refusals, exact targeted pop and optional push, waiting initial admission
with the new hash, a second reconfiguration on the SAME verified socket
removing that offer, repeated brand/mod metadata accepted in both new epochs,
final admission without an offer, 98 exact resent chunk
bodies and three player saves.

Native #1752 remains partial: no hot socket adoption, loaded/custom block
models or pack retry retention, native merged plugin assets, registries changed
by plugins, or translated protocol. No remote publication or deployment.
