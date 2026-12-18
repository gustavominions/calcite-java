# Pinned detached global/player mail barrier

Copy `player_mail_reference.calx` into `src/` of upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/player_mail_reference.calx -o /tmp/player-mail-reference
/tmp/player-mail-reference > /tmp/player-mail.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1PlayerMailTest > /tmp/player-mail.java.txt
diff -u /tmp/player-mail.calx.txt /tmp/player-mail.java.txt
```

The executable uses the actual `plugin.services.Post` send, deliver,
offline, snapshot and restore methods, with a synthetic Finder over
online-player facts. It compares oldest retained mail before global
FIFO before ascending unsigned region/FIFO. It also verifies retry
with a new owner, disconnect between routing and delivery, offline
drop when the keep flag is absent, sender and payload preservation,
the 1,024-entry and 8-MiB retained limits, zero-byte mail at the byte
limit, and the wrapping u64 drop count.

The Java projection is restricted to already committed global/player
mail. It uses an explicit online-owner snapshot, not a Finder callback
or an authoritative binding of its own. It preserves the original
ServiceHost per-message size and flag bounds; the chunk flag alone
does not retain a player message. It does not implement chunk or
entity mail. It produces inert owner and message descriptions, never
calls a plugin or sends a message, and does not check recipient-plugin
availability, wire handles, permissions, effects commit, or runtime
enablement.
