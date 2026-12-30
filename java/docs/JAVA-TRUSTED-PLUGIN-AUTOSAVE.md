# Trusted stock plugin autosave

Native `Network.autosave` resets its actual countdown, dispatches `autosave`
in the current global plugin turn, and saves the world; `save_level` settles
and flushes the plugin's records. A manual save doesn't fire this event.

The ordinary Java ticketed world's existing `StockMetadataCheckpoint` countdown
now owns the trusted hook. Only when that countdown is due, after a successful
nonterminal turn, does it send the immutable empty-field GLOBAL notification
and flush the actual trusted plugin records, before staging that world's save
cut. This replaces OnlineServer's separate modulo-based plugin flush for the
ordinary path; moving the countdown earlier or changing its reset interval no
longer loses or duplicates the trusted notification. Other owners, manual
checkpoints, recording and replay retain their separate existing paths.

The one captured callback is opt-in when an existing trusted plugin host or
local owner is present: no extra tick allocation, new tick/task budget, guest
event registration, capabilities, or authorization changes. Existing plugin
checkpoint I/O errors are logged and do not reinterpret world save ownership.
This does not claim the native ordering/format of all player, world and plugin
target files, or add a new plugin flush route for manual checkpoints.

`trusted_plugin_autosave_fixture.calx` drives the pinned source countdown and
the actual native `PluginHost.dispatch_event(EVENT_AUTOSAVE)` / service write
settlement / `Saving` plugin-file publication with the real SDK fixture shared
library (`trusted_plugin_autosave_plugin.calx`, events + persistence). Its cold
native `DiskFiles`/`Store` reads preserve the exact opaque NBT payloads. The
fixture does not link the full native Network server. Upstream
`src/test/plugin_events.calx:server_lifecycle` remains the full native owner
reference for the countdown, manual save and context.

`TrustedPluginAutosaveTest` runs the actual Java ordinary ticketed cohort and
stock world factory, with a real trusted JAR. Its two due cuts deliver four
ordered immutable callbacks at their active tick; it cold-reads the actual
plugin record during both callbacks' save cut (before the world target
changes), then again after a clean stop. The manual checkpoint, intermediate
turns, and a final otherwise-due terminal turn are silent. The real world is
cold-opened after the test. The native and Java raw opaque NBT results are
compared, not their different plugin save-file containers.
