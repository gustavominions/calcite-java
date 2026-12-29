# retained stock passive tag graph

Calx `0a957126`, `registry/tags.calx::load_tags_checked` and the final
registry/loot freeze. The physical Java selected-pack owner previously
flattened the synchronized stock tag packet back to value declarations.
Replacing a child then left its stock parents with their old member lists.

Restore precisely four stock parent relationships from the pinned
26.4.1 stock data: the instrument group parent refers to its two subordinate
horn groups; the three dimension timeline groups refer to the universal
timeline group. Every value and ID is taken from the authenticated packet.
No stock tag payload or JAR is distributed. The recovered graph is accepted
only after rebuilding and comparing every original member list in both
groups. This adds no archive reads to server startup. The immutable
snapshot retains actual authored fragments across sorted registry entry
overlays and later selected tag bindings, including replace and filter
semantics; unrelated groups keep their prior owner.

A filtered required child may cause a parent to fail to build, rather than
leave stale membership. In the witnessed native stock source the dimension
types retain the three timeline groups, and the pillager-outpost loot
definition retains the regular instrument group. Missing final referenced
tags refuse where those stock resources are still selected. For this
bounded stock owner the exception preserves the native missing-reference
lines and the specific holder refusal reason. It does not implement
general loot validation; the remaining synchronized and built-in stock
declaration graphs are still flattened.

The fixture executes native load/freeze against the local pinned stock
JAR and eleven authored, selected lower/upper directories. Nine bind:
stock, child replacements, distinct winning layers, timeline append/empty
and layer repair, filter+replacement, and an unreferenced instrument parent
which fails to build. Two refuse: filtered universal timeline and filtered
regular instrument child. The baseline Java production path fails on the
first instrument replacement (the parent retains the replaced members).

`StockPassiveTagGraphTest` checks 122 native tag rows across two cold opens
of initialized local worlds, all instrument/timeline entry keys and exact
original full and compact registry packets, unchanged pack/settings files,
two matching native holder refusals on retry, and exact repaired stock tag
packets. A derived snapshot retains its earlier selected child declaration
when a later layer replaces another child.

Reproduction (disposable native checkout, pinned stock JAR):

    python3 java/tools/reference/passive_tag_graph_inputs.py "$inputs" > "$result"
    cp java/tools/reference/passive_tag_graph_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/passive_tag_graph_fixture.calx -o "$fixture")
    "$fixture" "$stock_jar" "$inputs" >> "$result"
    cmp "$result" java/src/test/resources/calcite/pack/passive-tag-native.tsv

No new registry ID, codec family, clock/loot gameplay owner, guest,
transport admission, fallback, or runtime registry policy is introduced.
