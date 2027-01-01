# Retired local plugin saved records

Native Calcite `0a957126`: `ServiceHost.remove_plugin` removes the
incarnation's services, leaving saved data with the host. `Store.collect`
retains a refused file generation in its dirty set for the next flush.
Previously the trusted local Java owner removed its PluginHost entry
before disposal, and an I/O refusal could lose the accepted dirty CJP1
image when that instance's loader was closed.

The ordinary local host now retains only the dirty saved store under its
existing trusted ID when retirement's physical flush refuses. Transient
records and all callbacks/tasks/loader ownership are retired; no instance
is revived. The next host flush gives retained stores one attempt using
the same checked physical writer and keeps other owners progressing.
Same-ID load first completes that exact retained write or refuses before
opening another writer. A terminal close tries earlier pending owners once,
retains the failure and cannot report success on a repeated close while
saved data is still pending. This does not introduce a new journal or
promise crash durability for unpublished bytes. No disk format, guest ABI,
permission, data grant or deletion authority changes.

`trusted_retired_data_fixture.calx` invokes the native ServiceHost and
ordinary Saving lane using Calx `ff3db0fa`, LLVM 23.1.5. It seeds three
owned globals (11, 21, 31); alpha's replacement and gamma's last-record
removal are refused by physical directories at their exact data paths.
Beta's independent saved value 32 succeeds. Native Store.collect retains
the failed generation and the typed removal; after restoring the original
files, the next flush and a fresh Store cold read return 22, 32 and no gamma
record. Both native prior bytes are preserved across refusal. The final
alpha/beta files respectively have 89/88 gzip and 76/75 raw NBT bytes,
SHA-256
`4aa746082b7400d91c9e1a5c61fc7ec8bea565e91b084a41328ea7357bf71360`
and `268d78f1e317cfc7806a8992a95ec40b9e0afc26c7562a4820ef61aedcd50021`.
Gamma's file is absent.

`TrustedRetiredDataTest` uses actual isolated trusted SPI JARs and the
existing CJP1 writer/deletion intent, compares those three native rows,
and cold-opens the exact saved records. Replacing either blocked source
with the same bytes on a foreign inode is refused, leaving both foreign
files unchanged; restoring the original inode succeeds and gamma's
existing typed last-record intent retires fully. It confirms healthy
sibling progress, no retired callbacks, no stale sessions in the new or
cold instance, explicit terminal failure, and direct same-ID load after
repair. The previous Java host fails the next flush refusal check because
it discarded the retired dirty owner. This is the bounded ordinary saved
data lifecycle, not full native asynchronous saver or rescue-journal
parity.
