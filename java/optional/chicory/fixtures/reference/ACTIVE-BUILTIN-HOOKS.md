# Pinned built-in hook activity index

Copy `builtin_hooks_reference.calx` into `src/` of upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/builtin_hooks_reference.calx -o /tmp/builtin-hooks-reference
/tmp/builtin-hooks-reference > /tmp/builtin-hooks.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1ActiveHooksTest > /tmp/builtin-hooks.java.txt
diff -u /tmp/builtin-hooks.calx.txt /tmp/builtin-hooks.java.txt
```

The executable uses the actual `plugin.hooks.ActiveHooks` add,
membership, width and empty operations against inline inputs. It checks
every 64-bit word boundary, unsupported IDs, duplicate inserts and
unset nearby bits. The activity examples use the decision in
`loader.calx rebuild_hooks` (any enabled subscriber) with inert facts:
they do not run the plugin loader or inspect its live state.

The Java snapshot takes already committed plans and the authoritative
set of enabled plugins. It does not treat merely registered but disabled
plans or custom IDs as active built-in events. Its optional detached
route query skips list construction for an inactive ID and leaves
priority, target packing and authoritative load order unchanged for an
active one. The Java-only cases verify these route and immutability
properties. Rebuild the snapshot if enabled plugins or committed plans
change. It is not authorization to dispatch and is not connected to
server events, plugin execution or production defaults.
