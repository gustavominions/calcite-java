# Ordinary recovery after actual filesystem access refusal

Source: upstream #1761 (CAL-3141/CAL-3067), merge
`017587d14e94b348265e849e229256f47db1774c`. A failed disk read/write
must not be confused with the world being absent or the journal being
wrong, released or successfully applied.

The combined Java ordinary stock owner already has a narrower safe
mechanism: the journal is not removed on an I/O failure, startup refuses,
and a changing attempt has a durable marker plus before-images; the next
exclusive startup can resume it. It does not promise the native timed
whole-recovery retry/rollback protocol. In particular a late write
failure can leave an earlier journaled file already applied. The active
attempt and original journal must remain, so the owner must not serve
that partially applied world until recovery succeeds. The earlier
CAL-3121 change treats a genuinely absent primary separately from an
existing unreadable one; CAL-3208/CAL-3267 retain omitted journals.
No new production behavior is required for the tested preservation
contract.

`RescuePhysicalRefusalTest` uses an actual disposable POSIX stock save,
a valid format-2 journal with pending level metadata and terrain record,
and real OS permission restrictions (not an injected callback exception).
The fixture first checks that its effective user cannot read a
permission-denied file; it reports a skip, not a physical pass, where
POSIX access denial cannot be produced.

- Existing but unreadable `level.dat` despite its valid previous image,
  unreadable journal and unreadable targeted physical Anvil file each
  refuse startup with an actual AccessDeniedException before changing
  metadata/terrain or archiving a journal.
- A readable but unwritable region directory allows preflight; the
  pending level bytes are actually published, the durable attempt
  retains both old level and original physical region, and creation
  of the private region stage fails. The old region and exact original
  journal stay. A second startup with that journal unreadable also
  preserves the attempt marker and its contents.
- After a marked replay has completed, the real rescue directory is
  made unwritable. The actual production startup refuses at the
  final root-to-attempt journal rename, leaving the already applied
  region, journal and marker intact.

After each restriction is removed, real exclusive stock startup
completes. Exact pending primary bytes, previous level bytes, raw
terrain record, unchanged sibling, original journal bytes and
both region and level before-images are checked in the applied archive.
Existing attempt markers are retained byte-for-byte in their final
archive; the completed region is not rewritten after the denied
final move. All five cases and the additional denied resume passed
under the unprivileged Linux user (JDK 21, assertions enabled) against
the combined stock recovery and streaming rewrite overlays.

No claim of the complete native CAL-3141 contract: no injected full-disk
condition, Windows sharing/retry timing, whole-world rollback, mtime
restoration, unsupported provider/plugin file handling or non-cooperative
concurrent file replacement. The existing Java marked recovery requires
the user to resolve the underlying denial and restart rather than
silently dropping the journal or starting from an earlier save.
