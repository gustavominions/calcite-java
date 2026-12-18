# Detached manifest version values

`CalciteV1ManifestDigest.Version.parse` ports the original version value
used by the manifest digest. It accepts abbreviated versions, preserves
pre-release identifiers, validates but omits the build suffix, and uses
unsigned 64-bit components. This parses a string already supplied to the
caller; it does not parse TOML, open an archive, or authorize a plugin.

The native fixture also checks the neighboring metadata contract:
`Manifest.parse` preserves a supplied display name (including an empty
one), defaults a missing name to the ID, and keeps the raw version text
alongside the canonical value. Its hard and soft dependency tables are
separate; a compatible soft dependency influences load order while an
incompatible soft dependency does not. The Java change does not add a
native manifest parser or apply those dependency rules to Java SPI.

Copy `manifest_versions_reference.calx` into `src/` of pinned Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` and run
`calx run src/manifest_versions_reference.calx` with Calx
`v0.1.0-nightly.202612162121`. Its stdout is the Java classpath resource
`java/src/test/resources/calcite/plugin/manifest-version-vectors.tsv`.
Every input is an in-memory string. The Java test compares acceptance
and canonical versions, not diagnostic text or plugin load decisions.

## Detached version requirements

`CalciteV1VersionRequirement` keeps the number of components written in a
bound, separately from its canonical version. For example, `=1.2` accepts
`1.2.3`, while `=1.2.0` does not. All bounds must accept a candidate, and
prereleases additionally need at least one bound naming their release core.
The result is a metadata comparison, not a plugin admission decision.

Run `manifest_requirements_reference.calx` the same way to produce
`java/src/test/resources/calcite/plugin/manifest-requirement-vectors.tsv`.
The pinned fixture evaluates each fixed in-memory declaration against the
same version list and returns its original stored text and a match mask.
There is no dependency graph, plugin execution, or host access in this fixture.

## Detached dependency order

`CalciteV1ManifestOrder` projects ordered indices and typed failures for
already parsed, unique manifest rows. Compatible optional dependencies
influence the order. Missing or incompatible optional dependencies do
not. Hard failures propagate, and an optional edge can be waived only
when its target also waits on the same candidate. No launcher uses this
projection, and it does not read manifests, discover duplicates, or load
plugins.

Run `manifest_order_reference.calx` the same way to produce
`java/src/test/resources/calcite/plugin/manifest-order-vectors.tsv`.
This fixture calls the pinned native `plugin.loader.order` with synthetic
metadata rows only, without constructing a plugin host or using artifacts.
