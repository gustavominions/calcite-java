# native named state-provider table

Calx `worldgen.state_providers.Providers.ids` interns provider
references by their canonical ID inside the owning Catalog; direct
provider descriptions are read independently. Previously Java created
a new FeatureProviders for each placed feature and every nested read.
`StockFeatureCatalog` now binds one stock facts object, generator
bounds, predicates and named provider table. Its decoded named
providers are shared by actual direct/nested feature readers, biome
decorators and matching structure feature-pool readers. The ordinary
fresh/flat and detached structure generation callsites pass that same
catalog when the facts identity and bounds agree. Structure features
with distinct physical bounds keep their separate original context.

Names are inserted only after successful construction. The cached
relative parse depth preserves the former scalar recursion limit on
repeat references, including when a cached name occurs deep in a
fresh inline graph. Direct inline values are not interned. The
stock table and preparation lock belong to the existing detached
generation context, not a global pool or a cache of chunk outputs.
Selected/custom feature readers retain the previous independent
provider behavior; independent stock contexts never share providers.
No new declaration, plugin, world or feature-pool admission is added.
Native named configured/placed feature ID tables remain separate.

## Actual native witness

`tools/reference/stock_named_provider_catalog.calx` loads actual Calx
Catalog, the authenticated 26.4.1 server bundle, original Facts and
official configured features. It confirms 11 actual authored
configured source reads and 17 repeated/aliased provider references
part of those definitions, all resolving to the eight stock IDs.
Reading an already referenced name and its qualified alias appends
nothing. Equal inline fixed literals remain separate native entries.
It samples every one of the eight named providers at 64 actual
positions with varied terrain (including nonreplaceable and empty
cells). All 512 state/absent results and eight placement RNG tails
are exact in Java. The native compiler is
d41d6e119a66983359184bdde464281da7c4debb; native trace SHA-256:
`e964f932fecb5711b9f71d5c0c0618b614ef7d9e91aeb06ac6e1e58dc4bc7343`.

The Java comparison verifies one object for each native named ID,
different context owners, no direct literal identity reuse, no failed
name in the table, and identical acceptance/refusal for all cached
versus uncached nested depths 0–50. The old standalone noncatalog
path continues to decode independent named references.

The actual stock biome decoration and structure feature-pool readers
then decorate separate worlds: seed 5 old-growth pine taiga and seed
12 flower forest. Both produce physical cold FULL, 35,276 and 29,882
bytes, and complete nine-column feature frames. The matching
structure-context path reuses the same named flower provider; a
different generator-bound context cannot populate that passed table.
Old/new independent classpaths in the same JVM produce the exact raw
FULL and complete feature frame hashes:

| source | FULL SHA-256 | nine-column SHA-256 |
|---|---|---|
| pine taiga | 7f03e0b813e680eca36137016e434f866c43a7362e934a32f44c0bd4dd2a64b7 | 70f410ae40b70b6c6dd0bf6ddb40ac1a8f3f44b9d0b02024fce42df98f62220e |
| flower forest | 2d22774502cc254dbf53462ce5bffafde844ae59133bf846afc3172d465d3437 | 411e45e355317a04cdab71406220c14463c346b836a68dec0426077a1ef8eda3 |

Cold raw equality is checked within each run; the old/new shared-JVM
comparison controls immutable-map iteration order across processes.
The existing FeatureProviderFallback, StockMeadowDualNoise,
StockFeatureGroundColumn, ForestDecoration, StockTemplateFeatureOrder
(30,080 native bytes) and NativeFlatFeatureContext (237,568 blocks,
6,144 heights, exact ticks/marks, six physical FULL) pass unchanged.

The native witness can be reproduced by copying its module to
`src/test/stock_named_provider_catalog.calx` in the pinned native
checkout, building `calx build --release src/test/stock_named_provider_catalog.calx
-o fixture` and running with the authenticated
`oracle/jars/server-26.4.1.jar`. Run the Java
`StockNamedProviderCatalogTest` with the pinned feature/surface assets.
For the physical A/B use the existing independent-classloader
`tools/bench-end-spike-seed/PhysicalPair.java` runner with old and new
classpaths, followed by `calcite.world.StockNamedProviderCatalogTest physical`.

## Preparation measurement

The test's actual stock catalog preparation benchmark reads every
authored configured tree referring to soil_beneath_tree (44), plus
the five authored cave-vine/flower definitions; all eight named
holders are present in each shared catalog. A timed batch builds 24
independent such catalogs (1,176 configured feature readers).
Neither block placement nor chunk generation is measured here.

Six fresh JDK21 forks, CPU7, ABBAAB, four warm batches, previous
independent per-feature decoders vs new shared catalog:

| fork | variant | wall ms | thread CPU ms | allocated bytes |
|---|---|---:|---:|---:|
| 1 | previous | 319.199 | 137.498 | 396721552 |
| 2 | catalog | 640.793 | 499.415 | 386353344 |
| 3 | catalog | 216.975 | 129.407 | 386331072 |
| 4 | previous | 540.849 | 267.258 | 397317704 |
| 5 | previous | 285.054 | 170.284 | 396676704 |
| 6 | catalog | 220.645 | 138.493 | 385859712 |

Median allocation improves 396,721,552→386,331,072 bytes (2.62%);
timings are noisy and one candidate fork is slower, so no robust
speedup is claimed. The source-level holder identity and preparation
ownership are the actual port milestone. Reproduce using
`StockNamedProviderCatalogTest bench uncached` on the original build
and `StockNamedProviderCatalogTest bench shared` on this build. This
does not establish whole-generator or Java-vs-Calx runtime speed.
