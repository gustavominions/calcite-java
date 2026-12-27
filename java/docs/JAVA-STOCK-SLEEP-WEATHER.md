# Native stock sleep weather reset

Source: original Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`sleep_through_night`), `src/world/weather.calx`
(`Weather.reset`, `WeatherLevels.raining`, `advance`), and
`src/test/plugin_world_state.calx` (#1689). After weather advancement,
the native sleep owner moves the waking marker when advance_time permits,
wakes its sleepers, then resets the effective weather only if
advance_weather is enabled and the visible level rain level is above 0.2.
Resetting the bank preserves its clear timer; rain and thunder timers
and flags become zero/false and dirty. It does not fade or draw RNG at
the reset cut; the next ordinary weather turn handles those operations.

The actual Java cohort now calls the existing factory's weather owner
at the same post-wake cut. The bounded stock OnlineWorldFactory route
requires the ordinary vanilla non-recorded Overworld with its verified
default global clock and no weather overrides. It retains the current
stock sleep quorum, authenticated player owner, game rules, world
recipient selection, and every weather fade/RNG/packet path. The
advance_time rule does not gate the independent weather reset.

`StockSleepWeatherCycleTest` compares 552 rows to a freshly compiled
native source-slice witness, exact blob identities from the upstream
GitHub tree at the above revision. The five original weather/RNG/string
sources are pinned in `tools/reference/reproduce-stock-sleep-weather.sh`.
The older available Calx compiler cannot compile the full modern NBT
module (`@inline` unsupported), so the fixture extracts the original
weather type/method bodies unchanged, uses the original native random
modules, and uses the stock no-listener sleep reset predicate explicitly.
No native full-server test is claimed. Exact native fixture SHA-256:
`6f9bd7c1e783f0f92b0ce2d2cf9ad6533b716bb32fce95292822188f837f70f5`.
Each row compares old/new float bits, timer/dirty/rain/thunder fields,
raw RNG seed and ordered weather game-event IDs/f32 bodies in the source
realm and an independent non-weather realm. Storm, ordinary rain, dry,
disabled rule, fading-but-visible rain, and below-threshold controls
span 90 consecutive ordinary turns each; the clear timer is preserved
on reset. Non-Overworld and weather override routes refuse.

`StockSleepWeatherTcpTest` uses the actual production factory with
pinned stock bundle/registry and a synthetic encrypted local client.
A real saved red bed is used until the actual active player's 100-turn
wake. Both runs leave advance_time=false. One allows weather advancement,
the other does not. The owner stops at the wake cut, before any further
weather turn; visible rain/thunder levels remain 1.0, with no immediate
stop-rain packet, and the physical Anvil bed halves are unoccupied.
The exact cold weather file is 0/0/0 and clear for the first run,
0/100000/100000 and storm for the second. Both clean player saves and
paused night clock 13000 persist. The unmodified production baseline
fails the cold rain timer assertion (99877 instead of 0).

This is an additional #1689 stock behavior only. Native plugin
world_state/game_rule API 1.23 events, custom weather overrides and
world admission, recording, and full stock/client acceptance are not
claimed. No new authority, listener, recipient, or replay behavior.
