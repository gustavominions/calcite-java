# Custom-state template facts

The detached generated-state registry can now initialize a row from a
resolved vanilla template and typed effective overrides, instead of requiring
the caller to supply every section/heightmap flag manually.
Source: original Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/plugin/registries.calx` (`states_table`, `state_facts`),
`src/worldgen/facts.calx` (`extra_state_flags`, `extra_facts`,
`shape_facts`, `face_rect`, `rects_hold`, `rects_cover`, `face_held`),
and its assertions in `src/test/plugin_registries.calx`.

Explicit solidity takes precedence over replaceability and collision for
motion-blocking heightmaps. With no explicit solidity, nonempty collision
blocks motion unless replaceable; absent collision uses the template ocean
floor predicate. Explicit fluid presence clears inherited fluid-random-tick
flags; absence inherits both. Weathering or a random-tick callback forces
random ticks only when no per-state override is given. Air, opacity, emission
and remaining supported section flags inherit as before.

The optional geometry metadata is in block units, per custom state in
registry order. It retains separate collision and sturdy-support overrides,
including empty versus absent shapes, exact six face plane tests, union
coverage with native 1e-7 merging and strict interior tests, full/center/rigid
support, legacy solidity (including explicit override), and large collision
and top-any flags. A support override does not substitute the collision
shape. The named-state registry keeps that metadata; untouched stock or
manually resolved rows retain their previous behavior.

`CustomStateTemplateFactsTest` ports the native closed/open gate, fluid
template, implicit lamp, outside boxes, carpet, banner, and extended tunnel
assertions, including explicit support shape, weather/random tick and fluid
override cases. It checks all 37,840 stock template inheritance combinations,
12 custom named states, epsilon/union/degenerate geometry, section counts and
heightmaps in a real detached generated column, and physical Anvil save/reopen.

This is the existing detached generated registry boundary; it is not full
typed plugin registration, global/live custom state admission, custom fluid
IDs/ticking, signal callbacks, movement integration, or custom light face
geometry. Light scalar overrides use the existing inherited-template face
table. Fully live facts consumers and ABI hooks remain separate. The
assertions are source-equivalent Java tests; not a newly executed native
server/official client. No GPU or performance claim.
