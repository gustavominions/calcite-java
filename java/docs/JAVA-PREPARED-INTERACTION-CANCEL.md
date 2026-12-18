# Prepared block-interaction correction

A loaded `PreparedWorldEdit` owner with no pending teleport may stage
a typed click with an already-settled event-12 cancellation. The
action and verdict stay on
that edit lease and are consumed together on its next turn, including
if the normal click checks refuse it. No callback, module, ABI token
or peer packet route is introduced. Ordinary staged uses still have
no event verdict.

For an otherwise valid cancelled click the existing `PlayerBlockUse`
guard runs before it can place or debit stock. The owner sends all 46
inventory slots and the empty cursor with the next 15-bit menu state,
followed by the clicked and adjacent block corrections. The existing
prediction accumulator acknowledges the sequence on the next owner
tick. The guard does not publish a block/light edit.

`PreparedWorldEditTest` compares those four packet bodies to
`java/tools/reference/prepared_interaction_cancel_wire.calx` built at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The reference exercises the
original packet and stock codecs with compiled built-in registry data.
It does not run the original network owner or a plugin. The test also
checks an ineligible click and that the same ordinary placement still
works after the one-shot settled verdict was consumed.
