# Trusted local plugin lifecycle notices

The actual trusted Java `PluginHost` now delivers the native global immutable
`plugin_enabled` / `plugin_disabled` receipts to other enabled event listeners.
Committed startup emits in dependency/load order; successful selective reload
emits the old `reload` then new enabled pair only after the replacement commits.
No incarnation sees its own notice. Final shutdown proceeds in reverse load
order: on-unload and retirement finish before the earlier listeners receive the
notice. Explicit local unload uses the same actual retire path.

A callback/provider fault only queues a disable. The next global tick cut
publishes in FIFO order, after all callbacks have released their owner. Faults
while publishing append behind the remaining priorities and reload notices.
The existing trusted registration, phase, dependency, held-menu, persistence,
and classloader gates stay authoritative. These are JVM SPI events, not new
guest imports or an advertised ABI change. The JVM's existing advisory budget
still records ordinary faults; the native hard-budget `budget` reason is not
claimed. A refused replacement before retirement remains silent. The existing
Java failure after irrevocable retirement reports that real `unload` only; it
cannot claim native rollback/retention of the old instance.

`trusted_plugin_lifecycle_fixture.calx` executes the upstream native loader
and real SDK plugin shared libraries from `trusted_plugin_lifecycle_plugin.calx`
(compiled with the authentic `plugins/sdk`, using `--plugin` and the SDK's
`calcite.abi` unsafe-module allowance). Replicate the resulting library for
`watch`, `peer`, `trap` and `subject`, manifest API/version `1.0`/`1.0.0`, events
capability, dependencies forming that chain. Pass their containing world
folder (with `plugins/`) to the fixture. The raw native trace has 34 exact
ordered observer receipts and two faults over startup, success reload, next-tick
fault delivery, a silent extra tick and shutdown.

`TrustedPluginLifecycleNoticeTest` loads real isolated Java SPI JARs with the
same order, checks immutable callback fields, exact native trace, real old/new
incarnation and rejected capabilities, then cold-opens backed plugin records.
An additional Java-only boundary test verifies actual explicit unload, refusal
of a live dependent's owner, post-retirement failed replacement without a false
reload pair, and the exact cold observer record.
