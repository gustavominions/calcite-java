# Native coordinate completion and live source-local positions

Source: original Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1780, command/dispatcher.calx suggest_coordinates and
command/coordinates.calx LocalCoordinates.XYZ / Origin.point. Java basis
05356a51 plus the current source-port integration overlay. No performance,
authentication, plugin ABI, or privilege changes.

The direct suggestion method appends each missing coordinate, one at a
time, and validates the complete candidate with the existing command
coordinate reader. It preserves UTF-16 replacement offsets, the exactly
typed exclusion, local and relative notation, and empty-result range.
The online stock fallback occurs after existing recipe and stopwatch
suggestions and before trigger suggestions; existing plugin wrappers retain
their routing precedence. The fallback uses existing operator eligibility
(2–4) and only coordinate arguments for the current world block and item
block command routes plus direct execute positioned/if-block/unless-block.
The detached VECTOR / COLUMN / VECTOR_XZ cases are also checked against
native source; unsupported command roots are not newly advertised. This
does not implement the remaining full native argument completions of #1808
(literals, selectors, registries, and all other grammar branches).

The existing block-command input previously refused all caret coordinates,
including valid direct commands. It now evaluates the native float-rounded
yaw/pitch trigonometry and the local left/up/forward basis in native order,
then applies the existing finite/range/floor checks. World-relative and
absolute coordinates retain their existing interpretation. The synthesized
execute command source carries explicit local anchor lift, with the old
Player constructor preserved and default lift zero. It is used only for
local coordinates: an anchored world-relative command still starts at the
feet. Execute positioned resets the anchor as before. The execute-position
transform also uses the same exact native local basis, rather than its
former unrounded double trigonometry.

## Evidence

- The current native release compiler ff3db0faa built and ran an offline
  coordinate witness (tools/reference/coordinate_suggestions_fixture.calx).
  SHA-256 of this local native witness executable:
  `8ae05a15927a80e58604c6d05b4ee5a882c8891562f5b618cd498f855b393355`.
  It calls the original command tree, parser, suggestion context and
  suggestion merger (filters coordinate candidates only) and prints 17
  coordinate cases. Java verifies the same coordinate strings and exact
  UTF-16 ranges where the owner route is supported. The unintegrated
  teleport/spreadplayers/forceload cases are checked as detached
  coordinate argument types, not claims their complete commands exist.
- The native XYZ witness at (10,64,-3), pitch25 and yaw40,
  local left1.5/up0.75/forward-2, returned exact raw F64 bits
  `4028388f2fdf01d7 40506198cdce5dc9 c00973c1b47003fc`.
  Java asserts those bits, not a tolerance.
- StockCoordinateSuggestionsTest passed coordinate cases, replacement
  ranges, actual suggestion packet encode/readback, existing eligibility,
  unsupported/unrelated route refusal and multi-position groups.
- StockLocalCommandInputTest passed local rotation, floor, relative
  world, native bits and mixed/nonfinite rejection.
- Existing StockExecutePlanTest passed all its assertions unchanged.
- StockLocalBlockCommandOwnerTest created a real exclusively opened local
  saved world with 25 already-saved columns, held nine FULL columns and
  forbade fresh generation. Five actual StockWorldCommands edits succeeded:
  two direct local positions, nested execute anchored eyes (local lift),
  anchored world-relative command (feet), and positioned resetting the
  anchor. Operator-level 1 and mixed notation were refused. All five
  positions and the excluded feet-position check matched held state;
  ten owner publications were observed and all five edits were found in the
  reopened Anvil column. It uses the existing feature-facts asset fixture,
  not a network connection, authenticated player, or fake official client.

Build/run with the normal Java 21 source/test build and
`CALCITE_TEST_FEATURE_FACTS` pointing to the verified local feature facts
file. To rerun the native witness copy the reference fixture to
`src/rig/port_coordinate_witness.calx` in a disposable exact original
checkout, build `calx build --release src/rig/port_coordinate_witness.calx`
with its checked-in compiler pin, run and remove that untracked fixture.
Full source-port, inventory, cross-platform and playable-server results
remain separate.
