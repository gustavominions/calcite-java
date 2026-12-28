# local holder network sleep (D2663; upstream #1756)

The native supervisor retains a gate while the idle world saves and its
process exits. The gate answers status without waking and holds a login until
a successor takes it. The Java local holder now has an explicit bounded IPv4
loopback path for the same parked-state behavior:

  --play-supervised --world WORLD --assets ASSETS --host 127.0.0.1 --port 25565 --local-idle-seconds 30 --local-network-sleep

This option is separate from the earlier local idle console-only mode.
It requires an existing stock world, fixed local port, and no plugins,
recording, custom pack or signed chat. The holder owns that exact external
loopback port before starting a child. Each child uses an OS-assigned private
loopback port and publishes an atomic, nonce-bound readiness receipt only
after its real world owner opens. The external gate and that actual child
prove their per-generation shared holder identity with mutually authenticated
random challenges before relaying the original Minecraft bytes. Only the
exact IPv4 local source is admitted and the child sees the same IPv4 loopback
address. No auth field is read, rewritten, supplied or skipped by the gate.

An awake child receives the original raw stream, including incomplete
handshakes and legacy probes; the existing connection/pending-address gates
and online verifier still run. The holder keeps at most 64 external sockets.
After exclusive idle shutdown, the cleanly exited child's empty, already
validated status JSON is retained and answered by the gate without opening
the world. A parked modern login handshake for the current protocol wakes
the successor, but the holder retains that original socket until the new
child authenticates the holder transport. The encrypted login challenge
comes from the new child. Incompatible, transfer, malformed, status and
unfinished parked handshakes cannot wake it. Explicit console wake/stop also
works and stop retains priority over a successor.

The scope deliberately excludes remote listening, native socket descriptor
transfer, old protocol status while parked, parking during live handoff,
a request arriving in the exact draining backend-close race, and forwarding
arbitrary external addresses. The holder does not override a failed save,
failed child or existing rescue journal policy. The local port is released
when the holder itself exits.

LocalNetworkSleepSupervisorTest starts the actual held Java application on a
physical flat world; compares live/parked status and pong, proves the public
local port remains held after the first world/JVM exits, checks that bad
protocol login does not wake, and confirms the original parked LOGIN socket
reaches the next real JVM's ordinary online-mode challenge without sending
credentials to any external service. The pending login prevents sleep. Two
independent child generations save and reopen the same world; local stop
releases the held port. An unrelated generation's mutual transport proof is
also refused.
