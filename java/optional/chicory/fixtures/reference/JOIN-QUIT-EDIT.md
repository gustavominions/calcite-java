# Original-host check: optional join/quit announcement edits

Put `join_quit_edit_reference.calx` under `src/` in a disposable [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80) checkout. With Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/join_quit_edit_reference.calx -o join-quit-edit-reference
./join-quit-edit-reference
```

The original uses its actual registry-aware text validation, frame writer, HostBox and effect collector. Java's `CalciteV1JoinQuitEditTest` compares the supported plain-component subset: normalized replacement, optional suppression, validation ordering, live reread and retained old input, observer denial, failed-invocation rollback, and 139 admitted large edits before the cumulative 8 MiB quota refuses another. The Java codec intentionally refuses rich components and may apply stricter limits at the NBT resource boundary. An explicitly editable callback returns only a detached message decision. The default bridge is still read-only; neither fixture broadcasts or loads plugins.
