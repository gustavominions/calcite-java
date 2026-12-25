# declared shown-state receipt

CAL-2676 native `plugin/registries.calx::client_states` checks the block's own
`shown` syntax even if every state overrides it, then evaluates effective
state settings in order. `view_of` constructs the initial recipient states from
the effective shown text plus full matching property values, or the matched
vanilla template when absent. The shown state is separate from the generation
facts' matched template.

The detached block declaration compiler now accepts base and per-state shown
settings, preserving the same ordered override behavior as the other state
settings. It validates the base text with no inherited properties and each
effective state with its full properties; the compiled shown IDs do not
change inherited block facts. The existing recipient owner can consume the
declared shown IDs with a complete independent approval receipt for the same
registry/facts (canonical durable state name -> exact stock state ID).
Wrong, missing or noncanonical approval rows fail. The existing manually
approved stock view remains available unchanged. Neither a template, a
syntactically valid shown text nor this compiled candidate is itself approval.

Validation: independently specified stock IDs for eight declared states with
overlapping shown overrides, typed defaults, shared values and fallback;
base/effective invalid text and incomplete/wrong/noncanonical receipt refusals.
Actual physical Anvil FULL -> stock recipient projection and host reload check
all 4,096 cells; eight block deltas and default block type event match. Seven
existing typed block/entity/feature and native stock recipient regressions
pass, including 417,534 block tag membership checks and encrypted configuration
exchanges.

Scope: only the selected detached declarations and already-approved stock
recipient view; vanilla physical compatibility checks (`client_differs`),
modded-client permission, guest registration and a live custom world remain
separate. No performance claim.
