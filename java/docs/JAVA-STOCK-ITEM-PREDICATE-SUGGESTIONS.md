# Stock item predicate conditions

Native CAL-165/#1808 `src/command/dispatcher.calx` (`suggest_item_test`)
and `src/command/item_test.calx` (`Longest`, `item_test_wants`, `term`,
`test`) accumulate the suggestions at the furthest failed grammar
cursor. Equal-position failures merge; shorter failures are discarded.
Inside the predicate brackets the alternatives are `|`, conditions
are `,`, and a term may start with `!`. A saved component has a presence
form, a component equality `=`, or a predicate `~` when the corresponding
codec is available. Values use SNBT. Invalid values do not yield later
delimiter suggestions.

The already projected `/clear` and `/execute if|unless items entity`
scalar completion owner now uses this cursor algorithm for bracketed
conditions. Its iterative alternatives/conditions share the existing
operand budget and do not introduce a recursive grammar. It advertises
121 existing saved presence names (including `minecraft:count`, excluding
wire-only and unowned names), nine equality names and ten predicate names
(including count in each), all restricted to the current executable
`StockItemTest` owner. The existing owner's value compiler is shared
with completion validation; it is not a permissive independent parser.
The command still compiles/evaluates its complete predicate only through
its existing execution, slot and permission gates.

The existing OnlineServer scalar completion path supplies a read-only
lookup to the current world's existing loot enchantment-tag map, only
when a nested tagged predicate value actually requires it. Ordinary
names use the existing pinned stock enchantment registry. A missing
world or unknown tag is refused, never accepted as a fabricated empty
tag. No target selection, authority, command tree, registered codec,
item, permission or plugin behavior is added. The existing live owner
requires the type and condition bracket to be part of the same token;
separated `diamond [ ...` and unprojected block-item routes remain out.
Native generic unit-predicate `~` and `=` for components whose live
predicate compiler does not implement them are not advertised. Other
native predicates/components, custom registries, and unsupported command
paths still prevent claiming the whole #1808 revision.

`StockTargetSuggestionsTest`: 29 source-state cases across all three
existing operator levels (87 encoded packet responses with checked
ranges/order/no tooltips), plus five full projected list/cursor cases,
three lazy known/named/unknown enchantment-tag receipt controls and
existing permission/route/refusal checks. Expected cursor/choice states
are transcribed from the native `Longest`/`Want` grammar; not a claim that
all 121 projected names equal the full native registry.
`StockClearCommandTest`: real completed damage predicate passes existing
count-only/no-mutation query, then actual inventory removal and slot
publication while leaving the other sword intact. An actual official
`#treasure` loot tag completes the predicate, count-only clear reads the
existing inventory, unknown tag gives no choices and does not mutate.
`StockExecuteItemTest`: selected closing bracket on a typed count bound
feeds the real read-only slot owner and returns native count 10; existing
13 CAL-2783 rows, 46 enchantment rows, 38 potion rows and 44 firework rows
pass including before-slot-read refusals. Both owner tests ran using the
pinned official bundle and registry snapshot. Five other suggestion
suites and four command parser/item/predicate suites pass. No official
client, full generic native predicate, or data-pack authority claim.
