# Effective-world seed ownership

Original Calcite bdaf2b5b0da181edd88a616b3b213dd91b6a0d06 (CAL-3259,
#1828, `src/server/network.calx`) uses a dimension's generator seed, or
the server seed when there is no generator, including `seed_command(source)`.
Java's existing online owner formerly used one server-global command seed.
The command dispatch now requests the effective dimension's generation
seed from its ticketed world owner, using the exact selected stock generator
that owns the dimension, then falls back to the server seed when unavailable.
Nested `execute in` uses the same command source dimension. Stock shared-seed
worlds keep their existing values, permissions, feedback and text encoding.
No gameplay RNG is re-seeded.

Tests exercise the native seed values 5, 12 and 20261207 from
`src/test/plugin_live_seeds.calx` via synthetic separate owners and actual
command encoding, two nested execution contexts, and (with local surface and
feature assets) three real stock generator owner seeds. The existing exact
WorldgenRandom decoration masks vary by the expected selected seed.
Java's current saved-world empty-spawn proof already reads its selected
saved generation seed. This does not add initial animal generation,
live slime chunk rules, trial-spawner dispensing, or ABI dynamic plugin world
creation, and is not the native Wasm two-world integration test.
