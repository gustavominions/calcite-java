# supported target and resource completions

Additional partial #1808 source port from original Calcite
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Reuses the existing parsed
suggestion context, resource matching, cap and packet builder.

* Particle type: the actual stock particle parser and protocol Type
  registry jointly recognize the 128 IDs. They are the choices for
  the existing particle command, including after supported redirects.
  Parameter values and particle-specific options aren't suggested here.
* Item predicate type: existing `clear` and `execute if/unless items
  entity` paths offer item IDs, wildcard `*`, and tag `#` alternatives;
  tag identifiers replace the text **after** the hash. A completed
  item/tag/wildcard offers its condition-list opening. The actual
  StockBlockLoot object's immutable item-tag registry is the source
  of tag names in the live callback, the same registry whose members
  StockItemTest evaluates. A separated hash and identifier isn't a
  supported live token. Item-test component/predicate expressions and
  block entity inventory predicates are explicitly out of scope.
* Boolean game rules: for the already existing named boolean rule
  argument, the actual StockGameRules owner supplies known/number
  checks; false/true use native prefix matching and omitted exact
  text. Unknown, unavailable, disabled and numeric rules do not get
  new choices.

The tag and rule queries are performed only for matching contexts.
No new commands, advertised tree nodes, permissions, authentication
or plugin/ABI behavior are installed. Summon, locate, effect and
enchant are not current live owner handlers and remain outside this
slice, rather than exposing a false execution promise. The previous
scalar, named and material completions are unchanged.

## validation

The fixture `tools/reference/target_suggestions_fixture.calx` builds
actual original ItemCodecs with builtin registries. It supplies a
controlled three-tag fixture (not a live world or player data): two
namespaced Minecraft tags and one rig-namespaced tag. The same fixture
set is provided to Java. The original full command tree, parse_from,
suggestion_context, suggest_node and merge are used. The original
no-plugin 1000-choice final cap is applied.

Copy the fixture inside the pinned native checkout as
`src/rig/port_target_witness.calx` and compile with its pinned compiler:
`calx build --release src/rig/port_target_witness.calx -o target-witness`.
Run the executable and remove the temporary source afterwards.

40/40 native and Java TSV cases were byte-identical (full 128-particle
list, 1000-choice item ID/mark list, offsets including UTF-16 input,
tag namespaces, case, redirects and boolean choices). Identical TSV
SHA-256:
`e23601d650ca35e4149661dff61e0fd2b071f8a0d8348d3b08a6e11f04fc1a99`.
Native witness binary SHA-256:
`a1579d4568f0cd7c17f669e6b1ed5da32bf0d2533139ad99628c40997e60b367`.

StockTargetSuggestionsTest verifies small sets exactly, full lists
by digest and count, all actual Java suggestion packet fields at
levels 2..4, refusal of levels 0/1/5 and unsupported paths, absent
tag registry and lazy lookup. A selected tag is evaluated by actual
StockItemTest against a positive and a negative stack using the
controlled membership; a selected boolean value is parsed and
applied through the actual local StockGameRules codec. No claim of
a complete live tag registry differential is made from this
controlled fixture.

The existing StockParticleCommandTest also chooses minecraft:smoke
from a server response, executes the completed command through the
actual player owner callback and decodes the emitted particle
packet. It passed along with its existing native particle fixtures.

Regressions passed: StockScalarSuggestionsTest (39),
StockNamedArgumentSuggestionsTest (47), StockMaterialSuggestionsTest (45),
CommandParserTest, StockCoordinateSuggestionsTest, StockExecutePlanTest
and LiveItemPredicateColorTest (13 native predicate rows, compiled
match_tool and real locked-chest use/close). No official client,
network, whole-server performance or full #1808 claim.
