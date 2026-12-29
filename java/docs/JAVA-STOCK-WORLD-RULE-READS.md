# stock world-state and shown-rule publication

Source: `src/server/network.calx::world_row`, `rules_now`,
`publish_world_state`, `src/plugin/host.calx::world_game_rule` and
`src/world/game_rule_map.calx::RULES` (#1689).

The existing ordinary stock state reader now retains the immutable,
checked dimension descriptor and one shown-string map for the current
actual `StockGameRules.Snapshot`. Both are made on first use; no table
is needed for a server without such readers. The text map is generated
in native rule order and only contains enabled rules. A new actual
rule publication replaces it, whereas a no-change update retains it.
Shared rules don't resample the full world/environment on every query.
Local PvP and spawning still come from the current dimension border
owner and its effective global fallback. The actual dimension owner is
checked even for shared rules, including on cold first access: the
read cache cannot outlive the existing owner or be used by a foreign
thread.

The ordinary world row uses one current effective clock bank for its
default clock and overworld moon clock, and the actual effective weather
and local rain/thunder levels for its native environmental peek. Nether
remains clockless and fixed, End has its own fixed-time clock, and only
the ordinary Overworld clock has the pinned day length. No new
dimension, registry, feature, guest ABI, permission, setter or notice
scope is admitted.

`OnlineStockRuleReadOwnerTest` creates and cold-reopens the actual
ordinary stock world with pinned vanilla assets. The 59 native rule rows
are checked across all three worlds using the three native name forms:
531 comparisons (the disabled minecart rule is absent by default).
One-shot current rule publications, immutable old text, no-op updates,
missing/foreign dimensions and both initial/cached foreign-thread and
closed-owner refusal are tested. Local PvP and spawning changes use the
already admitted trusted owner, not a new permission. Actual global
clock/weather/moon, independent End clock, stopped-time flags, local
overrides and changed numeric rule persist exactly across cold reopen.
The 59th feature rule's source text is independently checked.

Scoped Java A/B, pinned CPU 8, JDK 21, 15,000 warmup and 150,000 measured
actual ordinary shared-rule reads in each fresh process, same stock assets,
input, and checksum 8497768125000. Baseline e013816 measured 441.758 and
479.951 ms, 172,523,920 and 170,466,440 allocated bytes. The candidate's
two initial trials measured 49.317 and 41.684 ms; after final lazy
owner-publication hardening, a further trial measured 47.685 ms and
2,402,192 allocated bytes. This is roughly 9.7x less elapsed time and
98.6% less allocation for this selected existing rule read compared to
the baseline median. It is not a native/whole-server benchmark.

The existing live ServiceLoader state-notice owner, clock-bank, saved
game-rule migration and both native weather suites also pass; dynamic
registry/world state and management-server integration remain separate.
