# Re-issue matched ordinary save bytes before retiring a crash journal

Source: upstream #1795 (CAL-2953/D2667), merge
`41ceaa0e2fb8a7e11d91eb9d553bd5121e420943`, current
`src/storage/rescue.calx::write_again` and
`src/storage/region.calx::write_chunks_again`. A failed disk writeback
may leave bytes visible in the operating-system cache even though they
were never made durable. Merely matching the journal and then issuing
a sync does not re-issue the failed write.

On Java's ordinary owned startup replay, matched regular files now
undergo an exact-content and writable-open check, then the same existing
staged atomic replacement and file/directory force as a changed record,
with the identical bytes. POSIX mode is copied when supported. They
read back as before, including `level.dat_old` remaining unchanged.
The ordinary live full-save checkpoint deliberately remains force-only:
it verifies a completed live save, not startup recovery from a
potentially failed writeback.

The existing Anvil region owner preflights each matched slot (including
one already cleared) against its exact journal or selected saved record.
It reissues only its allocated physical sector bytes at the current
offset, including any existing padding but never extending a partial
last sector. An external pointer's same compressed body is atomically
rewritten before the pointer, and only the already referenced sidecar
is touched. Re-checking inline content/external pointer protects the
old witness immediately before rewrite. All re-issued sectors are
forced, then the exact original raw region header is re-issued and
forced (including location and timestamp fields of already cleared
slots). The header/records are read back again; unknown extents, damaged
headers or failed writes refuse. No allocator changes, clear/reallocation,
or removal of an unreferenced sidecar. Changed records retain the existing
staged publication path. Matching re-issuance does not count as a logical
file/record change, create a fake before-image or begin a changing
attempt when every record was already matched. Failure propagates before
any journal retirement.

Validation in disposable actual stock saves (Linux JDK 21):
- Baseline red: level.dat kept its old sentinel mtime, showing that
  startup had only forced already-matching bytes.
- Live checkpoint with matched primary, inline terrain, actual external
  stored terrain and already-cleared entity record leaves all old mtimes.
  Cold owned startup then actually reissues all matched writes (each
  mtime changes, as in the native test). The complete ordinary region
  and entity-region file bytes, external body, level bytes, saved slot
  timestamps and unaffected neighbors are identical. An unreferenced
  sidecar beside the cleared entity is unchanged, including its mtime.
  The no-op journal retires without a changing attempt/archive.
- A mixed region with both changed and matched records restores the
  changed record, preserves matched physical allocation/padding and
  timestamps exactly, rewrites the matched external/primary bytes,
  archives the exact journal and actual region before-image without
  fabricating unchanged file before-images.
- Real POSIX denied creation of the matched-file replacement while the
  existing level remains writable leaves the exact journal and save
  intact; removing the denial permits the next actual startup to retire
  it. This permission witness is skipped where effective user/file system
  cannot produce the denial. No writeback fault or power cut was injected.
- Fourteen existing focused suites pass: RescueCompletedExternalClearTest,
  DynamicAnvilRescueTest, NativeRecoveryAttemptTest, RescueOversizedTerrainTest,
  RescueOversizedSplitRetirementTest, RescuePhysicalRefusalTest,
  StockRescueReplayTest, RescueRetirementTest, SavedWorldStartTest,
  DurableExternalReplacementTest, ExternalRegionDurabilityTest,
  DurableRegionCreationTest, ChunkSidecarFilesTest and WorldSavedDataDurabilityTest.

This is a new durability witness for the matched ordinary startup path,
not another assertion of oversized-read fallback coverage already tested
by CAL-3208/CAL-3267. The newer saved candidate selected by that path is
an ordinary match too. Native past-mark decisions, an empty terrain
record left entirely to its saved value (currently omitted by the Java
plan), provider durability, true Windows failed-sync/retry behavior,
whole-world rollback, shared ACL/ownership semantics and concurrent
out-of-band changes remain outside this subset.
