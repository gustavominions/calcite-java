# Pinned command parser: exact sealed slice

**Off by default.** The Java oracle's experimental command inspector matches the
entire published `command_parse` corpus when explicitly enabled with both
authenticated local inputs. It never registers a live handler, executes a command,
resolves a selector against a world, authorizes a player, invokes a click event, or
opens a dialog. A numeric permission level in a fixture is a hypothetical parser
input, not evidence of player authentication or operator authorization.

| Explicit inputs | Cases matching pinned Calcite | Cases matching recorded Mojang | Unimplemented |
| --- | ---: | ---: | ---: |
| Experimental parser disabled, assets present | 0 | 0 | 74,813 |
| Experimental parser only | 73,010 | 73,010 | 1,803 |
| Parser and authenticated registry snapshot | 74,193 | 74,193 | 620 |
| Parser, authenticated registry snapshot and verified bundle | 74,813 | 74,813 | 0 |

Each row selects the same 74,813 cases at Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`, game version 26.4.1. The
numbers are bit-exact outcomes on the two separate axes under the evidence
policy, not a count of valid commands. The corpus includes intentionally
invalid inputs; their parser context, cursor and diagnostic bytes must match.
The last row passes both selected-slice gates with no mismatches or errors.
The other rows have no mismatches but do not pass the selected-slice gates.
**The full server gates are still false.** The 11,163 cases outside this
selected probe are not executed by the command-only measurement.

Regenerate the MIT grammar projection with the pinned upstream checkout as
described in [the parser guide](JAVA-COMMAND-PARSE.md). The TSV contains
source-derived tree and registry data, not test cases, expected results or
Mojang archive contents. The optional registry and bundle inputs are local,
checksum-verified and never distributed by the Java port. No running Mojang
server, EULA acceptance or account login is needed.

From `java/`, with JDK 21 and the exact native adapter build receipt:

```sh
./build.sh test
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$PINNED_NATIVE_RIG" --native-receipt "$PINNED_NATIVE_RECEIPT" \
  --experimental-command-parse --registry-snapshot "$LOCAL_REGISTRY_EXPORT" \
  --vanilla-bundle "$LOCAL_OFFICIAL_BUNDLE" --probe command_parse \
  --gate native-slice --report /tmp/calcite-command-strict.json
```

The same report computes the recorded Mojang slice gate separately. Remove
one or both local input flags and run with `--gate observe` to reproduce
partial asset modes without forcing their expected gate failure. To verify
default-off advertisement, omit `--experimental-command-parse` even when
both authenticated assets are available.

Exactness is limited to this sealed syntax probe, not all possible parser
inputs. Examples outside it still deliberately return `unimplemented`, such
as unsupported inline feature providers or processors, localized diagnostics
for explicit selector component types, item profile properties, nested
component shapes, dialog input controls, and dialog or text click events.
Fresh supplemental examples exercise inert text, item and dialog structures
and their failure messages independently against the pinned native and
Mojang executables. They do not enter the table. Of ten extra configured
feature checks, Java matches native in all ten; Mojang differs in the
translation or formatting of four failures: `qa-feature-overflow`,
`qa-feature-xor-ambiguity`, `qa-feature-type-nonstring` and
`qa-feature-schedule-nonboolean`. These are not differences in the
sealed command probe. Neither reference axis is relaxed.
