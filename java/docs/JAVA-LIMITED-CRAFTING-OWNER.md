# live limited crafting

Native `server/network.calx::crafting_book` supplies the admitted player's recipe book while
`limited_crafting` is enabled. `world/menu.calx::craft_with` first finds the matching recipe,
then applies `is_special(at) || book.knows(at)`; an unknown ordinary first match makes no result
rather than searching for another usable match.

The existing Java player inventory and table owners previously passed an unconditional recipe
predicate. The new post-match usability callback is separate from the existing enabled predicate
and uses the ticketed world's live rule plus the same admitted book object used for recipe grants
and saves. Turning the rule off restores the previous matching behavior. An ordinary shaped,
shapeless or catalog-computed recipe requires its exact registered key in the book; registered
specials and the existing unkeyed special repair/book-copy recipes remain available. In
particular, computed does not mean special: the black-bundle transmute is gated while the
firework rocket is not. No item or remainder settlement changes, new client input, or registry
verification changes.

Validation uses an isolated detached identity catalog (test-only construction, not a new asset
loading path) with ordinary and shaped recipes and the production transmute and firework
implementations. Real player menu and table click handling confirms that the first locked match
cannot fall through to a learned overlapping recipe, rejected results leave ingredients and
crafted statistics unchanged, grants/revokes/toggles update the actual result, and the gated
2x2/3x3 crafts consume and count only accepted results. Exact native inventory and recipe-book
packet regressions also ran, including 19 quick-craft sequences with 85 checkpoints.

Scope: the gate follows the existing Java recipe-match ordering and recomputation points. It
does not implement native recipe hints/reloads, all stock recipe types, the native retained
result behavior for a live rule edit before the next grid recomputation, or newer plugin ABI
recipes. No verified full stock recipe fixture or official client was available in this run.
