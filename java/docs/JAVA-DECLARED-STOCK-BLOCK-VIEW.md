# declared block state recipient view

Native `plugin/block_views.calx::ClientFacts.shown` first matches all the existing
state's shared property names and values, then applies the explicit shown text's
property overrides. A declared block's default state is encoded durably as a bare
block name; that shorthand does not remove its actual property values.

The existing approved stock view now uses the declared codec's full properties for
every resolved state, including canonical bare-name defaults. The older manually
resolved state rows retain their previous behavior. A new explicit declared-view
factory binds the block types from the codec's actual default offsets in registry
order, using the same complete already-approved state representations and existing
block-type projection. Partial approval fails; known templates or guessed shown
names never satisfy approval. The factory does not admit a plugin, independently
approve physics or compatibility, or turn an opaque row into a typed state.

The directed regression originally failed on the default custom lit lamp (11627
instead of 11626). It now projects the correct lit lamp and wet top slab, preserving
explicit override precedence, and encodes a block event using the declared nonfirst
default state's granite block type. Actual Anvil read -> projected FULL packet and
reopened host palette compare all 4,096 cells without altering the save; delta and
configuration tag output, connection fallback precedence, and incomplete approval
refusal are checked. Six existing native packet/recipient suites pass, including
independent chunk/Play writers and encrypted configuration exchanges.

Scope: this is the already-approved stock recipient view, not native
`client_differs` admission, a live custom registry/guest ABI, custom items/entities,
or official-client acceptance. No performance claim.
