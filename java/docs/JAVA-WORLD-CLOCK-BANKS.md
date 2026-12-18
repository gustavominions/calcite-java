# Effective world clocks

`WorldClockBanks` reads caller-supplied immutable raw clock state. A
dimension without an override uses the global bank. A present local bank
replaces the entire global bank, even when decoded from an empty payload.
Missing entries in a partial local bank are local defaults, not inherited
global values.

The selected clocks keep their names, total ticks and raw fractional ticks
in the existing stock registry order. The readout exposes rate zero for a
paused clock or when the explicit `advance_time` rule is off. It does not
change either the saved nominal rates or pause flags. A frozen simulation
does not itself zero the rates: the rule and pause flags govern the
readout, while the owner is responsible for advancing its clocks.

`WorldClockBanksTest` compares 15 lines against
`tools/reference/world_clock_banks_fixture.calx`, using original
`Clocks.load`, `updates` and `tick` from
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The native fixture copies the
selector from `Network.clock_updates` and uses valid in-memory payloads
shaped like the clocks in `Dimension.settings_from`; it does not run
those surrounding owners or the server. SHA-256:
`51ea744d5187492d8f3ad0c124feb418f66bb005577d51137b1fcab3028069b2`.

This is not an override loader, registry expansion, tick loop, or host adapter.

## Global step before level work

The owner can call `WorldClockBanks.tick` once in an accepted global phase.
It advances the shared bank once and every local override, even for an
inactive dimension. A frozen simulation or disabled `advance_time` leaves
the banks unchanged. The independent game age can still advance while the
rule is disabled. The method neither supplies nor transforms the owner
timestamp, and it does not schedule a tick.

`WholeLevelClockBanksTest` uses the real Java `TickLoop`, `WholeRegions`
and `WholeLevelTicks`. It passes the same owner time through the global
phase and the level callbacks while the game age moves at the Overworld's
pivot. A rejected attempt does no clock or level work. A frozen accepted
attempt keeps the valid owner timestamp but does not advance the banks or
age. A late-active dimension sees its two accumulated clock steps on its
first visit. The original `Regions.tick_whole`, `TickRate` and `Clocks`
run in `tools/reference/whole_level_clock_banks_fixture.calx`, with just
the relevant global and level sequencing projected from pinned
`Network.global_phase` and `tick_level`. The 27-line traces match:
`5bcfc21deac5e65b80e7f2e22ce43bae7bc810065c0b5d8e534899371ea16856`.

No existing launch owner or gameplay callback is wired to this operation.
