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
existing Configuration resource-pack task; it does **not** implement
native plugin asset Play push or the connected hot-handoff status machine.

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

Native #1752 remains partial: no connected hot socket adoption or client's
loaded-pack marker/retry retention, plugin pack asset merge, dynamic
resource pack service, custom block model/display or translated registry
owner. No public remote listener or deployment is claimed.
