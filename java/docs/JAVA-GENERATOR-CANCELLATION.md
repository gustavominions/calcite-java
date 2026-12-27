# CAL-2493: canceled offline stock generation

Native D2652 (`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`):
`src/render/generator.calx:Fresh.start` installs cancellation
handling before starting generation so Ctrl+C need not abandon its
temporary Anvil files. `Making.make` drops pending work on
cancellation, `src/render/generate.calx:cut_short` refuses a partial
picture/check, and `run_drawing` / `run_check` remove their
disposable folder regardless of the result.

The equivalent existing Java private stock-generation owner now
holds a scoped scratch directory and shutdown acknowledgment.
A JVM shutdown interrupts the actual generation owner and waits
for its private cleanup. Checker worker pools stop and close before
the sole owner deletes the private tree; the hook itself does not
delete files while workers are writing. An ordinary in-process
interrupt follows the same failure/cleanup path. Interrupt checks
guard individual detached cohort advances, independent feature
forks and completed group publication, as well as final rendering
and physical comparisons. Cancellation cannot return an incomplete
picture or an equality result.

The stock generator CLI also owns a distinct final PNG publication
fence. Cancellation and atomic movement of the complete encoded
picture are serialized; an existing user output is untouched if
cancellation wins. Only the newly created staging file is deleted,
not an output supplied by the caller. Successful publication is
unchanged. These are ordinary JVM shutdown semantics rather than
native signal-handler exit text or codes.

`OfflineGenerationCancellationTest` exercises actual stock End
generation, including a renderer interrupted immediately after
one completed private Anvil write and a checker interrupted after
the first full four-center physical run. Both refuse and preserve
the thread interruption; all owned scratch files are removed. On
Linux, the test also launches the real CLI in a private asset and
temporary folder, waits for a physical region file, then interrupts
the renderer and checker processes. Both exit unsuccessfully,
remove owned scratch, leave the preexisting user PNG bytes intact,
and don't report a completed render/check.

This is the native offline stock cancellation/cleanup behavior,
not native plugin failure handling, the shared mutable
pregeneration scheduler, arbitrary providers or live runtime
termination. Windows in-process cancellation is covered by the same
code; no Windows console signal equivalence is claimed.
