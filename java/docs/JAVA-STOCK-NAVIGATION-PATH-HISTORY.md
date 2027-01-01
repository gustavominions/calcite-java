# stock navigation path history

Pinned Calx `0a957126`, `world/navigation.calx`: `nodes_at`,
`nodes_about`, `nodes_of`, `about_path`, `put_path`, `stop`,
`move_along`, `create_paths` and `recompute`.

The common actual ordinary stock dry ground navigation owner now retains
the exact path identity lifetime from CAL-160:

- The current path's full node count is available only for its own ID,
  including when its cursor has reached the end. Its previous/next pair
  exists only once started and before completion.
- Replacing or stopping a path records its released ID and that exact
  cursor pair (even a missing pair). The oldest of five entries is
  released; the native last four remain. Searches not taken as the
  current path cannot acquire a fabricated released cursor.
- Same-node reuse retains the original path identity and cursor;
  native recomputation installs its new identity at node zero, recording
  the old cursor without resetting the independent stuck-check anchor.
- Speculative resident-turn copies share an immutable history prefix.
  Releasing a path in a candidate cannot change the former owner or an
  already accepted view. History holds only IDs and at most two block
  positions per released path, not old full paths or terrain references.

The existing live farm, temptation, FollowParent, dry Blaze and zombie
owners use this same path state. This changes no admissions, goal selection,
motion, geometry/holder fences, ticket acquisition, saved body format or
public brain, plugin or debug authority. The history remains transient
with the actual entity navigation owner, not an invented cold-save field.
Broader native brains and previously fenced dispatches remain separate.

## native and physical proof

The existing actual native ground-follow fixture accepts an optional
`history` argument, printing `nodes_of` and `about_path` for each
numbered path and two impossible identities. The existing output without
that argument regenerates byte-for-byte under native compiler
`ff3db0fa`, release x86-64-v3. The new 231-row witness has SHA-256
`92fce5b529755cd5f2b02d64f75fd7047ac79abbc08639aafe5980d77adcf848`.

The actual `StockGroundFollowOwnerTest` compares 808 paired native
identity queries, 214 full-node counts and 335 nonempty node pairs
across 231 physical observations, including 107 actual live temptation
turns (flat and wall detour), retargets, stops, stuck and elapsed-time
retirement. At the end of the seven-path route, IDs 1 and 2 are evicted,
3 through 6 retain their exact last pairs and 7 remains current. Every
previous accepted live snapshot remains immutable across the next turn;
a discarded candidate stop also preserves the original. Cold body reopen
retains no transient navigation state.

The production strict farm editor's prior native exact reproduction now
also checks the real released cursor on all immediate and delayed
recomputations: 2,816 accepted body frames, eight immediate rebuilds,
ten delayed retries, 20 cold reopens and 1,970 ordered retained nodes.
The previous proven visibility, holder, shell and no-new-UNKNOWN refusals
are unchanged.

Five additional actual physical native suites pass for temptation,
FollowParent, zombie chase, pig Stroll and grounded Blaze. This completes
the scoped shared path identity lifetime, not all native navigation
types or aggregate parity/performance.
