# Settlement after an item-consumed hook

Both instant and timed consumption call the original
`network.allow_item_consumed` before applying gameplay effects. With no
listener or no owner loan, the event guard allows the prepared use.
After a loan returns, the already settled cancellation and the current
stack in that same hand decide it. A noncancelled result does not permit
consuming a stack that the event replaced.

The isolated `CalciteV1ItemUse.allowConsumption` takes trusted owner
snapshots and returns only this decision. It compares with the original
`world.menu.same_stack`: item, count and component patch, not whole NBT
or encoded bytes. Patch comparison preserves raw NBT, compares ordinary
text colors by RGB, and uses exact numeric tag bits. Missing count and
patch use the original defaults. No item is consumed, no hand is looked
up and no server or plugin is loaded by this method.

The native fixture calls unchanged `world.menu.same_stack` and
projects the surrounding `allow_item_consumed` guard. The Java test
uses fixed canonical NBT input, including an empty hand, changed count
or item, cancellation, absent loan, nested components, raw custom data
and signed zero. It does not execute the original network caller or
validate live owner integration.

Copy `item_consumption_guard_reference.calx` into `src/` of a disposable
checkout at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Use Calx
`34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/item_consumption_guard_reference.calx -o /tmp/item-consumption-guard
/tmp/item-consumption-guard > item-consumption-guard-native.tsv
```
