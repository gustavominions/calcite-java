# Local tick failure and orderly stop

`TickLoopStopBoundaryTest` checks the owner contract independently of a
server or supervisor. A false readiness result does not count as a tick.
When the barrier requests an orderly stop, the accepted tick still reaches
`finish`. A throw in world work skips that tick's barrier and finish; a
throw in finish leaves that tick uncounted even if its barrier already ran.
In both cases `failure()` retains the actual exception after close.

The constructor with `stopOnOwner` runs that action once after the last
successful tick returns, on the same thread as the tick. It does not run
the action when the callback throws, even if shutdown was already
requested. If the stop action itself throws, the completed count remains,
but `failure()` makes the shutdown unsuccessful. Calling `close()` again
does not retry the action. The phased constructors do not accept an owner
stop action. A supervisor must explicitly own that boundary, and must not
infer successful teardown from the count or from `awaitStopped()` alone.

The native sequencing basis is pinned Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:
`Regions.tick_whole` stops before later phases if the early gate rejects
the attempt; `Network.tick` calls `finish_tick` only when the whole tick
returns complete. For an active tick, `stop_if_due` runs within that tail,
after settling, not as a general finally block. Native panic handling also
deliberately does not save fresh state from the interrupted owner
(`server/crash_keeper.calx`). This is a source comparison of the
boundaries, not a native crash/teardown test or a claim that Java's completed
count is the original server's tick counter.
