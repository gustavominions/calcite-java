# Held column air-row proof

The stock Java chunk now keeps the conservative per-section 16-bit Y mask
and lazily exact sixteen row occupancy counts from Calx 0a957126,
`world/chunk.calx`'s `Section.set_block`, `recount`,
`non_empty_y_mask`, and `ensure_y_mask`. A set mask bit means a row may
contain non-air; a clear bit proves all 256 cells are air. Uniform solid,
empty-to-nonempty, removal of the last cell in a row, last-cell-in-section,
and restore/recount have the original conservative branches. The counts
are owner-local and derived only, never serialized. The inclusive vertical
mask test follows `server/level.calx:chunk_air_rows`; the stock reader
materializes missing counts for a partial occupied section when needed.

The existing `LiveItemPhysics` stock collider/support and swept body
collection use the proof only from authoritative, already held ordinary
columns and the pinned stock shape catalog. Every row in the *actual
collector shell*, including the outside dynamic piston/lid epsilon rows,
must be certified empty. A missing/withdrawn body, non-stock registry or
shape catalog, out-of-bounds span, or uncertain probe falls back to the
same ordered individual reads and missing-column handling. The actual
clipping, support, gravity, and movement code is unchanged. The probe
cannot start generation, request a ticket, or expose a live column to
another owner.

## Validation

- 8,568 inclusive row-range checks against direct cells, with explicit
  conservative and exact mask transitions, three stock air types, uniform
  sections, row counts reaching 256, edits, restore/recount, vertical
  section seams and a 65-section column. Declared custom facts are refused
  by the stock proof.
- 1,920 actual owner collision lists and movement results compared against
  the same stock catalog loaded without its proof gate; three additional
  four-column corner proof/neighbor-edit/neighbor-clear checks. The actual
  proof materializes the cleared mask after a forced recount. No extra
  terrain loads.
- Existing WorldChunk golden hashes, ChunkHotReads, CellGroups (47,840
  stock/custom checks), ResidentDynamicLanding (60 held-up items on live
  fences/walls/gates/lids/pistons; persisted and reopened), ResidentWaterFall,
  ResidentCorpseTravel, ResidentItemEscape and ResidentGrowthRoom pass.

No fresh executable Calx run or speed measurement is claimed. The proof is
source-based prerequisite for #1816/#1829, not a native chunk request trace.
A complete port still needs the actual four-slot FULL read/UNKNOWN cache,
ordered ticket publication, the native inside-effects owner and fast slime
movement. The Java proof deliberately does not create or reorder tickets.
