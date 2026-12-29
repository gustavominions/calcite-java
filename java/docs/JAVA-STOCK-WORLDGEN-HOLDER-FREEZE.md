# retained named stock worldgen holder freeze

Native source `0a957126`: `registry/load.calx::world_registries`,
`read_synced` and `freeze`, `registry/codecs.calx::biome`,
`registry/variants.calx::spawn_selectors`. These holders are validated
in the same load as synchronized registries, but the server omits them
from the network NBT of biomes and cat variants.

Java previously discarded those references after decoding a selected
biome or cat variant: `ServerRegistryEntries.verifyFrozen` only knew
synchronized registries. The physical selected-pack owner could publish
a registry referring to a missing carver, placed feature or structure.
Removing a stock generator name or the retained cat's tag could also
leave a ghost reference which was not in the wire snapshot.

The new named-only freeze uses the exact stock identities from the
pinned native archive (4 carvers, 299 placed features, 52 structures).
It accounts for filters and the captured winning stock names, including
the existing holder tag owner with the native source graph. The 33 stock
structure tags and their ordered bound members are independently checked
at startup. It also checks selected references and retained stock
owner references when the relevant graph changes. Other unchanged groups
need no repeated retained-source proof. Selected replacements use their
own decoded references, never the stock version they superseded.
The native source fixture reads **all** 34 synchronized registry codecs
and their full variants where present. Across these three named registry
groups, the actual 2,941 distinct retained references belong only to stock
biomes (176 carver and 2,764 placed-feature references) and the cat
`all_black` structure-tag holder (one reference). This is not an invented
list or a flattened network approximation.

Only the authenticated stock identities are used for named holder
existence. A new selected name that would require a new worldgen identity
is still outside this stock owner; no numeric registry ID, generation,
plugin, client or filesystem authority is added. A selected source's
name is not interpreted as its generator configuration. The chosen tag
graph is bounded (128 selected declarations, 16,384 selected entries),
and absent retained source provenance is refused if the relevant graph
changes. The table contains factual names, ordered holder edges and
flags, not original archive documents or generator definitions.

Compact publication must preserve the prior selected source as well.
`PinnedVanillaRegistrySnapshot.withRegistryEntries` used to recreate
every unchanged compact row in the same registry as a known stock
row. Sequential overlays now retain that row's original compact body
and validate its identity against the already-held full table. Stock
provenance is therefore not inferred from equal network NBT or lost by
an unrelated same-registry overlay. This preserves existing source data
and IDs, not a new trust or admission path.

Evidence:
- The pinned native source fixture provides all 355 names, 33 authored
  tag graphs and native bound rows, and 2,941 retained holder references.
  The factual table is also checked against names in the actual verified
  local official archive.
- Native actual `load_registries` selected folder cases: four successful
  cases opened twice through the physical Java `SavedWorldStart`; 1,164
  exact full/compact NBT bytes. Seven native unbound diagnostics match,
  retry refuses and all seven cold repairs recover identical packets.
  A removed stock placed feature used only by the replaced biome is
  correctly not retained as a ghost holder.
- One deliberate new-name registry-only native control is still refused
  by the stock Java owner. The inherited same-NBT/nonstock provenance
  control is also refused when the relevant graph changes.
- Native combined two-biome selected source full and compact packet
  lengths/SHA-256 are exactly reproduced by two cold sequential overlays
  and a physical combined selection (full 21,310, compact 1,839 bytes).
  Previous compact bodies remain present; no ID changes.
- Existing earlier compiled Java fails the native missing-carver refusal.

Regenerate the reference in the pinned Calx source checkout. The source
fixture emits one row per reference; fold only contiguous sorted owner
rows to make the main factual table smaller. Copy the two fixture
`.calx` sources to `src/` first.

```sh
calx build --release src/stock_worldgen_holder_source_fixture.calx -o /tmp/stock-worldgen-holder-source
/tmp/stock-worldgen-holder-source /path/to/server-26.4.1.jar |
awk 'BEGIN{FS=OFS="\t"} $1!="ref"{print;next}
     {k=$1 FS $2 FS $3 FS $4;if(k!=prior&&prior!=""){print prior,refs;refs=""}
      refs=(refs==""?$5:refs "," $5);prior=k}
     END{if(prior!="")print prior,refs}' > stock-worldgen-holders-26.4.1.tsv
calx build --release src/stock_worldgen_holder_freeze_fixture.calx -o /tmp/stock-worldgen-holder-freeze
/tmp/stock-worldgen-holder-freeze /path/to/server-26.4.1.jar /tmp/private-worldgen-holder-fixtures > stock-worldgen-holder-freeze-native.tsv
```
