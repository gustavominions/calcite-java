# Interrupted archive of journals containing oversized terrain

Source: upstream #1838 (CAL-3267/CAL-3247), merge
`51b92b4ddb324e4d7ac360b6e753dc1d966f07c3`. The native ordinary recovery
now moves every journal containing omitted data into its active attempt
before ending it. The already-existing Java stock
`NativeRecoveryAttempt.finish` uses this archive sequence for every changing
attempt: check exact named journal hashes, replay, durably move each remaining
journal from the root into the attempt directory, and only then rename the
attempt to its final applied archive. Resume reads the union of root and
attempt logs. The preceding Java CAL-3208 patch ensures even a no-op with
oversized newest terrain cannot take the deletion-only retirement path.
No additional production behavior is needed for this CAL-3267 subset.

`RescueOversizedSplitRetirementTest` exercises two ordinary journals and
three omitted newest records: one strictly newer saved terrain (kept), one
older saved terrain with readable fallback (restored), one oversized-only
absent slot (kept absent). An ordinary latest valid journal chunk is restored
independently even though the world's saved timestamp is later. Both journals
contain indispensable data and oversized records.

Five actual child JVMs terminate at controlled disk states: marker durable but
before replay; replay durable before any journal moves; first journal durably
moved; second journal durably moved (opposite split); both journals durably
moved before the final archive rename. The fixture uses the real attempt
marker, stock replay, and production before-image helper, then establishes
the exact intermediate rename/sync state before halting the child. It is
not injecting a fault into the platform move syscall, simulating Windows,
or claiming power-loss emulation. The next startup enters the real production
owner's resume path. In the two split cases a deliberately altered local
journal copy is also refused without changing marker, other journal or world,
then restored to its original bytes before the valid resume.

Every case checks exact original journal bytes and attempt marker in the
applied archive, the exact region before-image, identical three completion
notices, raw reopened terrain streams, unchanged newer saved timestamp and
unrelated neighbor, and absence of the omitted-only chunk. Where the child
had finished replay, the whole region file stays byte-for-byte unchanged on
resume. A further normal startup does not rewrite that region or remove
the archived journals. All five passed locally with assertions enabled on
JDK 21, against the preceding Java CAL-3121/CAL-3208 overlays.

The separate CAL-3247 native written-past marker semantics and native
`older=` marks remain unsupported in this Java scope. It does not add a
provider journal, change plugin file handling, or assert full upstream
crash recovery parity.
