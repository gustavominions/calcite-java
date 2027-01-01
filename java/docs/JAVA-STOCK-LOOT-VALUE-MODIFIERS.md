# Detached stock loot component values

Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/loot.calx::modify_stack_or_throw`, `with_potion`,
`set_stew_effect`, `set_ominous_bottle_amplifier` and `Stack.set`.

The official stock server data has 58 occurrences of these modifiers:
52 set-potion rows over 21 distinct potion IDs, three stew rows, and
three ominous-bottle rows. The Java detached immutable component
calculation ports this source without changing live loot table
eligibility, container/item admission, menu actions, codec limits,
plugin behavior, or any transactions.

* SetPotion replaces only the potion holder, retaining the canonical
  typed custom color, effects and name. Its source has no RNG draw.
* SetStewEffect picks one ordered entry, draws its inclusive duration,
  converts seconds to ticks for noninstantaneous effects, and appends
  rather than replaces the existing stew list. Saturation stays in
  ticks. The explicit default duration is omitted by the saved codec.
* SetOminousBottleAmplifier samples its bounded integer provider and
  clamps between 0 and 4. The default amplifier is elided just as
  native Stack.set elides an item's default component.

The supported compiled number providers are stock literal/inclusive
uniform only. Contextual providers, conditions, foreign item IDs,
malformed/extra fields and unknown effect/potion types are refused.
The pure value owner is not a supplied-NBT decoder; it receives a
typed detached Stack. Existing narrower live potion/stew validation
is deliberately untouched.

The native fixture loads the original verified stock jar and verifies
that every input modifier occurs in the named actual source loot
table. Calls run the real native modifier with the existing
`EmptyLevel` that panics on any attempted world access. The Java test
independently enumerates all source occurrences directly from the
verified official jar and checks the modifier/item/table binding.

With assertions enabled, 58 actual authored occurrences, 392
independent native/Java comparisons, 62,746 native NBT bytes compared
as complete structural tags, exact raw RNG states, 20 instantaneous
and 172 ordinary stew outcomes, and six default-elided amplifiers
passed. Canonical existing component data, unrelated repair cost and
stack counts were included. Four invalid-input/unsupported-provider
refusals and an empty-input no-draw control also pass. No raw NBT
compound key-order or live server parity claim.

## Reproduction

Native source hashes:

* `world/loot.calx`: d67edfd82a99a1c5178bf8dae324199d661a398eb7e5ca6e8cb2d939382ab215
* `java/src/test/resources/calcite/runtime/stock_loot_empty_level.calx`:
  de9f5cc44cd718f02a1a014faf3772b514e7a83a3720eef96906e59b8fd1f181

Use the pinned native nightly 0.1.0-nightly.202612241209 and LLVM
23.1.5. Copy `java/tools/reference/stock_loot_value_modifiers_fixture.calx`
and the existing `stock_loot_empty_level.calx` into the pinned native
checkout's `src/`, then:

```sh
calx build --release --cpu x86-64-v3 src/stock_loot_value_modifiers_fixture.calx -o /tmp/stock-loot-values
/tmp/stock-loot-values /path/to/server-26.4.1.jar /path/to/stock-loot-value-modifiers-input.tsv > stock-loot-value-modifiers-source.tsv
```

Input TSV SHA-256:
`f79dbf3f36eeeaa883a713016c097333203f80869a2f538b55545356e9039883`.
Output TSV SHA-256:
`ad1df49baeef0d86df39fddac85dd9fb3099aa5eddca23574e74a21a6b78502b`.

Run `calcite.runtime.StockLootValueModifiersTest` with assertions and
`CALCITE_TEST_PLAY_ASSETS` pointing to the verified stock assets.
