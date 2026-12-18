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

This is not an override loader, registry expansion, timer, or host adapter.
