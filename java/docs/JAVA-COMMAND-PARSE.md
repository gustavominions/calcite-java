# Experimental command parsing (Minecraft 26.4.1)

This feature is **off by default**. It is a detached syntax inspector, not a
command processor or authentication check. The caller supplies the hypothetical
permission level used for parsing. No point of this code executes a command,
applies permissions to a player, or accepts live server traffic.

This slice ports the MIT-licensed Calcite command reader and dispatcher semantics
at `2246d8100a78d9ab7784a3907e5d95fb0e051c80` using Java, without a runtime
Brigadier or Minecraft dependency. Dimension-independent grammar includes the
2,471 nodes, parent/redirect indices, executable bits, minimum permission levels
and argument wire properties. These are extracted from the original immutable
`src/command/tree.calx` Git object, plus entity names from
`src/registry/builtin.calx`. The generated TSV is MIT-attributed and includes
both source digests. It contains no sealed case inputs, answers or hashes; no
Mojang JAR or archive contents are bundled. Mojang's MIT
[Brigadier API](https://github.com/Mojang/brigadier) is a primary upstream
source for dispatcher semantics, not a linked dependency here.

Features verified in this slice include literal-before-argument selection,
per-node permission filtering, nested redirects, UTF-16 spans, primitive
arguments, coordinates, entity-type registry validation, entity selectors (including nested message
selectors, score and advancement maps, bounds, duplicate rules and player-only
constraints), block states and tag predicates using the production Java state
registry, retained slot-range syntax, bounded typed SNBT prefix parsing, NBT path grammar and
structured NBT translation diagnostics. Unported argument parsers return explicit
`unimplemented` rather than guessing a parse or treating the input as invalid.
The largest remaining reason families are item stacks and predicates, registry-valued arguments, and a few
complex component and loot-related grammars.

## Build and measure

```sh
python3 tools/generate-command-grammar.py --upstream "$UPSTREAM" \
  --output src/main/resources/calcite/command/vanilla-26.4.1.tsv
./build.sh test
python3 tools/parity_inventory.py --upstream "$UPSTREAM" \
  --classes target/jdk-build/classes --experimental-command-parse \
  --probe command_parse --native-adapter "$PINNED_CALX_RIG" \
  --native-receipt "$PINNED_CALX_RECEIPT" --gate observe \
  --report /tmp/calcite-command-parse-parity.json
```

The experimental slice matches **68,399/74,813 sealed parser cases**
on both axes (exact pinned original Calcite output and independently recorded
Vanilla digests), with 6,414 explicitly unimplemented and no mismatches. A
targeted supplemental suite also checks fresh Mojang 26.4.1 diagnostic/UTF-16
results and expected refusals; those examples are not counted in the sealed
numbers. The general native and Vanilla full gates do not pass. The strict
slice gate also deliberately fails when this incomplete probe is selected
explicitly. This parser's size in the corpus makes its coverage a poor metric
for whether the Java server works or can execute commands.
