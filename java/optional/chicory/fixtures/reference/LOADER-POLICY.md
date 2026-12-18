# Pinned loader metadata policy comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`loader_policy_reference.calx` to that checkout's `src/`:

```sh
calx build --release src/loader_policy_reference.calx -o /tmp/loader-policy-reference
/tmp/loader-policy-reference
```

The fixture exercises the actual pinned `Manifest.parse`, `api_problem`,
reserved namespaces, `Policy.parse`, `decide`, `budgets` and pure
`abi_v1.check_call` on synthetic metadata. It prints all eight combinations
of trusted status, explicit allow and explicit deny over the ABI's 20 known
capabilities. It verifies requested-only decisions, diagnostics in request
order, future minor version acceptance, partial/max budget overrides, and
the `session_op` special case: explicit allow is necessary, and deny still
wins. For other capabilities, the original explicit allow or trust can win
over deny; the report describes that compatibility behavior, not a grant.

Java accepts bounded, already parsed facts. Reserved-ID and ABI-major
checks, protocol-pin mismatch reporting, and clearing the raw-packet
feature when no pin is declared follow the source in `plugin.loader`.
The fixture separately checks the pure ABI feature/capability results
without invoking a packet function. No TOML parser, artifact acceptance,
dependency resolution, source/native trust activation, real capability
application, lifecycle invocation, binary opening or guest execution is
performed by the Java report.
