# authenticated stock structure-holder data owner

The native `worldgen.locate.wanted_structures` and `structure_tag`
resolve structure holder identities before a search. This is a
registry/data operation, not a placement or chunk access operation.
Java previously had structure-set tags but not this distinct
ordinary stock structure-holder catalog.

The actual `StructureAssets.open(local, verifiedBundle)` scan now
reads the 33 authenticated stock structure tag documents from the
same pinned JAR as the definition and template assets. It
cross-checks the complete 52 named structure IDs in that archive
with the existing checksum-verified structure asset registry. An
asset-only reader does not acquire a tag catalog. The existing
structure-set tag owner is unchanged.

The new package-private `StockStructureHolders` resolves:
- one identifier, with the native default/empty namespace and
  resource-location character checks, or an absent unknown/invalid
  identity;
- a direct list, retaining input order and duplicate valid
  identities, skipping unknown/invalid identities;
- an actual stock tag, retaining ordered first occurrence,
  expanding nested entries in their authored position, validating
  required/optional entries and nested cycles.

The tag parser retains native layer order and replace behavior,
including the original partial issuance/visiting behavior when an
optional nested expansion fails. Layered and malformed input is
exercised only in the detached test's tiny control documents over
the same stock registry. No runtime caller can supply a custom
tag pack or arbitrary structure registry through this new owner.
The production catalog comes only from the verified stock bundle,
which already provides the authenticated single stock layer.
Arbitrary custom pack merge and malformed external data are not
a new supported production admission.

`StockWorldGeneration.resolveStockStructureHolders` exposes the
actual authenticated owner internally; an unowned asset source
returns absence, not a fabricated registry. The method resolves
names only: no command change, locate execution, ticket request,
new structure creation, provider, or live authority is added.
An existing known-start/placement gate is not changed by a
positive holder resolution.

## original native source comparison

`java/tools/reference/stock_structure_holders_fixture.calx` uses
the pinned d41d6e11 compiler, original native `Structures.read`,
`wanted_structures` and `structure_tag`, and the actual verified
stock 26.4.1 JAR. Original source hashes:

- `src/worldgen/locate.calx`:
  c976127baebbd2004ee136ad676200984ddea87d8aa203c8ddc2853c6bad2950
- `src/worldgen/structures.calx`:
  795192195f751abe3138e7d44fa6c55a6048678183c2e6c990dd099e58f3c682
- `src/resources/identifier.calx`:
  c632a0ded00ac6a05f0bf08fba05ab854b39c4ed879c1bfd853cede279c75a6a

The native fixture visits all 33 physical stock tag documents
and all 52 named native stock structures. The 66 expanded tag
entries preserve their actual native ordering, including
`dolphin_located`'s nested ocean-ruin then shipwreck holders.
The native receipt additionally includes qualified/unqualified/
empty namespace aliases, unknown and invalid IDs, direct lists
with duplicates and invalid entries, and 15 detached parser
controls. These cover required/optional missing names, nesting,
layer replace, retained partial optional results, repeated
failed nesting, cycles, invalid identifiers, malformed scalar/
root entries, and empty valid tags.

`NativeStockStructureHoldersTest` passed **117/117 exact
native rows**: 97 successful, seven absent, 13 exact error
diagnostics. The full stock cases come through the actual verified
Java generator's holder API, not a synthetic registry. Both the
asset-only holder source and an unowned generator are checked to
remain refused. The deliberately malformed controls remain test
fixtures; arbitrary external malformed data diagnostics have not
been granted a new production scope.

The native TSV is 9,271 bytes, SHA-256
e9b8b155d8690d86c2f5cd0ff89349f230ef9df7dd193d61f7991bcd25feb1c8.
It is stored in `native-stock-structure-holders.tsv.gz`. To
reproduce with the pinned compiler and native sources:

```sh
cp java/tools/reference/stock_structure_holders_fixture.calx src/stock_structure_holders_fixture.calx
calx build src/stock_structure_holders_fixture.calx -o /tmp/stock-structure-holders
/tmp/stock-structure-holders /path/to/server-26.4.1.jar > /tmp/native-stock-structure-holders.tsv
rm src/stock_structure_holders_fixture.calx
```

Use `CALCITE_TEST_PLAY_ASSETS` for the Java source test. The
original native fixture was compiled without release/LTO because
this is an immutable data owner, not a timed calculation. No
whole-server, live search, gameplay or performance claim.
