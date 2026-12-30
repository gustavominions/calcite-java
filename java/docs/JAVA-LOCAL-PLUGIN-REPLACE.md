# Local plugin records: native replace semantics

Native `src/server/saving.calx` `write_plugin_file` sends a nonempty
fixed plugin file through `src/storage/world.calx` `replace_file`
(D188). It opens the existing name writable even when the encoded
bytes are identical, skips an exact identical healthy save without
changing its time or syncing, and stages/syncs/replaces the entire
image when `anew` follows an unsuccessful save (CAL-2891). Native
`write_one` retains the refused image; a lost receipt after a rename
does not become an identical healthy no-op.

The existing fixed local CJP1 owner now applies the same three
behaviors. No new destination is published until the existing target
can be opened without truncation and its full SHA-256, size, inode and
directory owner match the accepted source. Exact unchanged serialized
bytes are compared against the actual file in bounded 8 KiB blocks,
without a second whole-image allocation, stage, write, force or
rename. The existing record format, sorted keys, total quota, saved
versus session split and tombstone path are retained. A failed
checkpoint is kept dirty and sets `anew`; even an identical visible
body must be restaged and durably reissued. After a completed move,
the exact staged inode and digest become the source for a future
reissue, with the directory fence still mandatory. Same-byte
substitution of a different physical inode is conservatively refused.
No new file is opened/created when the prior target is absent; the
existing atomic stage creates it whole. No guest import, provider,
authorization or arbitrary deletion is introduced.

Actual POSIX regular-filesystem `PluginRecordReplaceTest` runs the
existing trusted ServiceLoader host. Identical healthy writes leave
the exact inode, mtime and bytes; JFR observes zero owner file writes
and zero force calls. Existing read-only file is physically refused
for both identical and changed content, with its bytes/inode intact.
After permission repair an unchanged refused image reissues with one
physical write, two force events and a new inode. A same-byte foreign
inode is refused and both it and the original retained source are
preserved. An actual atomic rename of an eight-mebibyte saved payload
is observed by a concurrent fixture which removes directory read
permission while retaining search/write. The real directory force
then returns AccessDeniedException after publication; no successful
receipt occurs. Restoring permission reissues the exact visible bytes
on a new inode and fences the directory. A subsequent identical
healthy checkpoint keeps the same inode. All eight 1 MiB records and
their small companion are verified on cold file open and actual
trusted host reopen. The focused permission-control test skips (77)
on filesystems without the required POSIX access/identity behavior.

Native source is direct for this behavior, not a new execution of
the native binary or native NBT-format parity: CJP1 is Java-only.
The explicit local implementation remains separate from native
external-provider and hot-restart storage admission. Existing local
record, quota, independent writer, tombstone, trusted host and
session-data regressions passed.
