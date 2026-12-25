# CAL-1820 / #1777 — exact existing session.lock marker stays untouched

Source `ellipog/calcite@5c9c25593969349be4ad2f7b725eac71aed119b2`, `src/storage/world.calx` take_lock/holds and `src/test/cal_1820.calx`. Holds means the entire file equals the 3-byte snowman, not just its prefix. Java base `05356a51` unconditionally marked and forced existing lock.

Fix: acquire exclusive lease as before, using READ+WRITE on existing file (fall back to WRITE on denied read), then check exact contents through the same locked channel, after the same regular-file/single-hardlink preflight. Skip marker write+force only for exact 3-byte marker; otherwise keep prior absolute-position prefix write and force, no truncate. Existing marker on a non-verifiable hardlink count still follows prior fail-safe behavior.

Actual POSIX fixture, JDK21, Linux uid 1000: baseline explicitly fails because correct marker's old mtime changes. Candidate preserves exact bytes and mtime, denies a second exclusive lease without writing, repairs empty/wrong/short/longer and marker-prefix-with-extra-byte cases (tail exact), admits write-only lock and marks it, denies an exact-marker hard-linked path and leaves target unchanged, preserves level.dat bytes. Five standalone suites passed: SavedWorldLockMarkerTest, SavedWorldStartTest, LevelDatFileTest, DynamicAnvilRescueTest, StockRescueReplayTest. Applied check also passes against parent's integrated source archive (read-only check).

Remaining native #1777 changes (shared light/item metadata and packed flat-light even_layers) are storage layout/performance work and not changed here. Native #1818/CAL-3146 (d8db8168) concerns fallback to memory if installed-game or Mojang vanilla stretch can't be cached. Java OnlineServer/OnlineWorldFactory use explicit local assets and verified local server JAR; no native vanilla fetch/cache boot owner, only authentication HTTP. Repeated local archive reading is an independent performance concern, not evidence of duplicate unsafe fetch, so no fake boot cache or network flow was added. #1839 startup seed atomic init handled elsewhere.

No timing/speed claim, no publication or shared source edits.
