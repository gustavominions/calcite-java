# Trusted local plugin reload records

Source: native Calcite `0a957126`, `plugin.storage.Store.set_aside` and
`plugin.service_host.ServiceHost.set_aside` (CAL-1734).
A successful native reload commits old region writes and `on_unload` before
new `on_load`, retaining saved and session records. The previous Java trusted
leaf reload instead constructed a fresh snapshot store and lost transient data.

The existing exact same-ID/capabilities/dependencies local reload cold
validates its saved image as before, then copies the predecessor's bounded
session records before new activation. Both directory identities, saved-image
digest and inode must match, with a fresh physical read at handoff. Foreign
owners are refused and the existing combined quotas remain. The copied session
records never enter the saved image or share byte arrays with the retired
instance. No CJP1 format, guest ABI, permissions, ordinary unload, owner
expiry or cold-start change; post-retirement activation failure continues to
retire the old Java instance rather than claiming native rollback.

`trusted_plugin_reload_session_fixture.calx` uses the actual native loader,
two ask/finish-reload cycles and the ordinary native `Saving` lane. Build
`trusted_plugin_reload_session_plugin.calx` with `calx build --plugin
--safe-only`, the pinned SDK and the `calcite.abi` unsafe-module allowance.
Place `records.so` and its manifest in a private fixture's `plugins/`:
id `records`, version `1.0.0`, api_version `1.0`, capabilities
`["persistence"]`. Compile the fixture from native `src/` using
Calx `ff3db0fa` / LLVM 23.1.5 and pass the fixture directory; run a separate
process with the extra argument `cold`. Eight actual native load/unload rows
match. The physical native `plugins-data/records/global.dat` files are
91 gzip bytes each (78 raw NBT bytes), with only saved counter 33 then 44.
SHA-256: `5838ef067283d85fd430050412783b29e0a15a7c2ca01a8018dfbae7257da83e`
and `0ebfe743df3d163303e5632209c92a5b7dc40aee931cf56d03843e83bea5901d`.

`TrustedPluginReloadSessionTest` compares all eight native rows using real
isolated Java JARs. It also checks player/world/chunk scope, expiration before
reload, foreign same-byte inode refusal, four cold saved-image checks,
independent plugin identity, explicit unload, capability refusal, and failed
activation. The prior Java implementation fails because transient owner
records disappear. The global native NBT payload matches the actual CJP1
saved blob; file formats themselves remain distinct. This is a focused local
data-lifecycle owner, not full CAL-1734 or hot restart closure.
