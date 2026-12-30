# Stock saved dry construction post-processing

The ordinary current saved SPAWN/FULL marked owner previously rejected
every dry FenceBlock, IronBarsBlock (panes and bars), and WallBlock.
Their complete native 26.4.1 stock families comprise 14, 26 and 37
block types respectively. They now use the existing pure notified-side
stock join and wall geometry in the actual saved post-processing pass,
in native west/east/north/south/down/up order, retaining the same
section/insertion mark order and committing only the resulting state
changes through the existing held light/save owner.

The stock static connection exception, wall and wall-post tag bits, and
above collision coverage are derived from the existing authenticated
StockFluidFacts and the same native-derived stock cover table used by
the live wall owner. The new packaged 26.4.1 table is 75,680 decoded
bytes; gzip SHA-256
`81ea04874c84aec16ad675d09cf562a4514cc6547a40997f015a1f91731627b6`.
`GenerateSavedPostJoinFacts <pinned-feature-facts.gz> --check` reproduces
all bytes. The actual current saved block state and every required
same-column neighbor are read; unknown position-dependent support
does not become a disconnection unless another native join term
independently decides it. Waterlogged/fluid, unknown dynamic
coverage/support and cross-column reads remain refused. Existing
marked, source, held, edit, sidecar and light/save admission do not
change; no arbitrary block shape, fluid tick, provider or gameplay
authority is granted.

## Native dry source and actual physical mark pass

`native_saved_post_join_shapes.calx` uses the actual native
`update_from_neighbours` from Calx `0a957126` and flags 276 write, the
exact dry branch of `world.post_process.post_process`, on the actual
native Region/RegionChunk with official 26.4.1 registries. The six
patterns for each of the 77 stock block owners cover stale side flags,
solid and exceptional side supports, same/different fences, stock
panes/walls, both gate axes, isolated posts, above full/honey/slab/wall
cover and post-override contexts. All 462 native before/after records
and their actual neighbor states are retained. Raw reference is 20,344
bytes, SHA-256
`aa285d77499aac6076ccea6374ba82b12bee06424c254bf080357a67fae33901`.
This directly exercises native dry shape execution on a real Region,
rather than a source-extracted mock. It is not a claim of a full native
Level run (the pinned compiler does not have the sqlite backup APIs
needed to import the newer native Level).

`calcite.runtime.SavedPostJoinShapesTest <native-binary>` compares the
complete ordered transition plan and physical states, then uses the
real existing stock saved SPAWN→held FULL→block-ready post-processing
owner. No missing chunk generation is permitted. All 462 native results
and 436 actual changes are exact; stored marks survive until block
readiness and then clear only following the actual light/save pass.
The cold MCA read is byte-identical, every native neighbor cell is
unchanged and 16 physical halo byte comparisons are unchanged. Dry
cross-column, dynamic piston support and waterlogged marks refuse the
detached pass without writes.
