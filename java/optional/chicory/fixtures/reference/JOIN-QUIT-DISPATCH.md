# Original-host check: detached join/quit dispatch

Copy `join_quit_dispatch_reference.calx` to `src/` in a disposable [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d810a78d9ab7784a3907e5d95fb0e051c80) checkout. Use Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/join_quit_dispatch_reference.calx -o join-quit-dispatch-reference
./join-quit-dispatch-reference
```

The fixture obtains subscription masks and individual edits directly from the original ABI dispatcher, registry-aware HostBox and effect collector. Its fixed priority/load-order loop follows the original loader source. A successful early edit reaches the next call; a later failed call's two staged edits are discarded together, and the observer cannot replace the result. The check also covers one-plugin-only selection. The Java rehearsal uses the same successful and failed chains plus scripted skip/disable envelopes. Neither side boots a plugin loader, runs real handlers, opens a public listener, broadcasts, or measures timeouts.
