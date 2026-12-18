# Prepared advance-time rule

`AdvanceTimeRule.readCanonical` reads only the canonical
`minecraft:advance_time` value supplied by the owner. An empty input means
the caller already knows the rule is absent, not that a rule source is
unavailable. This does not load or normalize a rule map or guess a value
for an unprepared owner.

Pinned Calcite's `read_rules` uses the numeric NBT BOOL conversion: zero
(including signed zero) is false, nonzero is true, and a missing or
discarded nonnumeric value leaves this rule at true. A fraction is not
truncated to an integer. The 18-line fixture calls original `read_rules`
and the one-rule fallback from `calcite.calx:rules_of` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Trace SHA-256:
`a2840132a86fc296e1e34ae1a9157c66020ec658bc1f42f6bbdcec908761d063`.

The detached whole-level fixture now supplies explicit decoded values for
this flag. Its pinned trace is unchanged: a running tick with this rule
off leaves clock banks alone but advances Overworld game age at the
normal pivot. A rejected or frozen attempt does not use the rule to
override its gate. No existing owner is wired to this reader.
