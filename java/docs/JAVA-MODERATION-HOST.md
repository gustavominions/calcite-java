# Moderation host

`BannedPlayersFile` reads and atomically replaces an explicitly supplied
`banned-players.json`. It preserves untouched entries and rejects a file
changed since its last read. The caller must own the file exclusively.

Create `CalciteV1ModerationHost` with the file snapshot, a server epoch and a
thread-safe millisecond clock. Wrap only authorized global command and task
hooks with `wrap`. Pass `verifier` around the authoritative login verifier and
`cohort` around the cohort callbacks. The latter publishes accepted changes at
the barrier and closes sessions whose UUID is banned on the next turn.

The file publisher persists bans. A composed publisher can also notify other
server components. Failed publication fences the host. The loader accepts the
standard date and expiry fields and rejects malformed entries. It does not
implement the full upstream access-list loading and recovery behavior. The
moderation host is opt-in and has not been exercised with a real plugin.
