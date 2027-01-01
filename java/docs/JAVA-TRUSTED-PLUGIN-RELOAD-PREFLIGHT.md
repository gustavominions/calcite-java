# Local trusted reload preflight

Native Calcite `0a957126` / CAL-1734 `PluginHost.swap_in` opens the new
backend and obtains its guard before unloading the running version. Java
previously validated only the new manifest before retiring the existing trusted
leaf; a missing or malformed provider could destroy the live instance without
even having a candidate to initialize.

The existing trusted same-ID/capabilities/dependencies local reload now
resolves the one JAR-local service provider before retirement, but does not
initialize its class, instantiate it, or call a plugin. Reuse that prepared
classloader/provider for activation only after the old unload and existing
physical data handoff. Check the JAR's physical key, size, modification time
and full streaming SHA-256 before mapping, after linking and again before
initialization (the plugin directory remains operator-controlled). The
candidate closes on pre-retirement refusal; its prior incarnation, listener,
task, persisted image and session records remain live.

A genuine constructor/activation refusal after old retirement still reports
retirement, not rollback. Likewise, a physically substituted same-byte JAR
at the actual unload cut cannot initialize the preflighted candidate. No
grant, ABI, trust, dependency, active-owned menu/storage or permission change.
Full native failure rollback after `on_unload` requires retained execution
ownership and transactional service snapshots that the Java host does not
yet have; this change deliberately does not re-activate a retired version.

`trusted_plugin_reload_preflight_fixture.calx` uses the real native loader,
atomic replacement of the local fixture's valid library by five invalid
bytes, one failed ask/finish-reload, restoration of the library, one
successful reload and the ordinary `Saving` lane. Build the same
`trusted_plugin_reload_session_plugin.calx` and private manifest as in
[JVM reload records](JAVA-TRUSTED-PLUGIN-RELOAD-RECORDS.md), using pinned
Calx `ff3db0fa` and LLVM 23.1.5. Run the fixture in one process and again
with the extra `cold` argument in a new process. Seven exact observed
lifecycle rows include one pre-retirement refusal without callbacks.
Two native physical `plugins-data/records/global.dat` images had only saved
counter 22 then 33 (91 gzip bytes and 78 raw NBT bytes each):
SHA-256 `bef8299bad342633a021dd9c127b6ae803cb3bb583079cad69a2c2f77adb0687`
and `5838ef067283d85fd430050412783b29e0a15a7c2ca01a8018dfbae7257da83e`.

`TrustedPluginReloadPreflightTest` compares the seven rows from actual
isolated Java SPI JARs and cold CJP1 saved bytes. The previous Java
implementation fails the first malformed-provider refusal. The candidate
passes absent service, absent class, wrong type and two providers, preserving
the active listener and scheduled task and the unchanged exact saved-file
inode/bytes. A static initialization/constructor marker remains absent for
refused replacements; post-retirement failure and same-byte foreign artifact
replacement have separate negative controls. This is the bounded
pre-retirement source behavior, not full native CAL-1734 rollback.
