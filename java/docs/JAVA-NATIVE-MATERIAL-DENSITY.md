# Native material density functions

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, `worldgen/material.calx` and the ordinary `rig.surface.run_surface` owner.

The ore rule's prefilled density and point richness/gap were already used by the Java material owner. The former Java reader silently ignored all three normal-noise shift inputs and only recognized a small arithmetic subset. The material reader now delegates unary/binary arithmetic, selectors, gradient tiling/anchors, lerp, power, rounding and seeded normal-noise shifts to the same Java numeric implementations already used by density probes. Existing stock references, noise keys, settings, and the material/positional RNG owner remain unchanged. No new asset provider, registry, live admission, or cache authority is introduced. The existing specialized linear-grid path remains in place.

The direct native driver loads the pinned vanilla bundle, real block and biome registries, and calls `run_surface` on five checked-in input profiles. Native responses are stored as gzip-compressed ordinary rig frames.

- Previous code: 12,438 changed blocks in the two valid shifted profiles, 2 other valid profiles refused, default stock profile exact.
- Current code: 11 chunks, 360,448 block states, 111,942 iron/raw/filler states, zero differences or refusals, all 935,540 frame payload bytes exact.
- The actual Java material output passes the existing feature handoff, 3x3 lighting and physical Anvil write/read owner for each of the 11 native columns; every reopened block state and saved document is exact. No default performance claim.

Reproduce:

```sh
java/tools/reference/reproduce-native-stock-material.sh /path/to/native /path/to/calx /path/to/server-26.4.1.jar | gzip -n -9 > calx.frames.gz
```

The focused Java suite is `calcite.world.NativeMaterialDensityTest` with `CALCITE_TEST_SURFACE_ASSETS` set to the pinned stock surface export.
