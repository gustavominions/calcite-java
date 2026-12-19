# Saved local world time

The opt-in `PreparedLocalService.runWithSavedWorldTime` uses the same
bounded pose-only local owner as [the clock preview](JAVA-PREPARED-LOCAL-WORLD-TIME.md).
It detaches the last accepted game-age and clock snapshot on the owner.
After the peer and writer have both drained cleanly, the storage lane checks
the world lease and writes it. The default server, the preview and the
existing local service keep their old behavior. There is no periodic save.

The save records `Time` and caller-clock `LastPlayed` in current
`level.dat`, moves a copy of its previous bytes to `level.dat_old`, and
publishes the current versioned `world_clocks.dat` only when the clocks
are dirty. A missing clock file starts fresh and dirty; an existing
unchanged clock file is not rewritten. Both paths, the old level backup
and their source hashes are checked before publication. All new bytes are
encoded and staged before the existing pose flush and the time writes.

The world lock remains held through all writes. Each time file is replaced
individually. A publication failure fences that open world lease and
reports potentially partial data; there is no cross-file crash atomicity,
automatic recovery or permission to edit a live save outside this route.

`PreparedLocalSavedWorldTimeTest` holds the peer's writer open to prove
that neither time file changes before it drains, checks the previous level
backup, then reopens the saved world. The test also covers a changed
clock source, an injected failure after publishing the level, and the
dirty/clean distinction for present and missing clock files.

The [native fixture](../tools/reference/local_world_time_save_fixture.calx)
uses the original clock and level codecs and the original freeze/step state.
The decoded local write matches the fixture's selected level fields
(`Time`, `LastPlayed`, in fixture order) and its complete uncompressed
clock envelope, byte for byte, on Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` and
`faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`. Both runs produced the fixture
SHA-256 `ebe848a07d241b83cbe463bca6edf94a91c28ea8a41f31b3651e55a7af6ebf8b`.
This tests the data fields, not gzip bytes, crash recovery, or a production server.
