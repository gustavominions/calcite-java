# Composed density transforms

`--density-extended-slice` enables detached density expressions in the
oracle and parity inventory. It adds nested spline, upscale, domain warp,
surface search, cache and blend handling alongside arithmetic and named noise.
The mode accepts direct roots without a settings override. It also handles
the inline `end_outer_islands` function and the `minecraft:end/islands`
reference, including use inside composed expressions. The End function
always initializes its simplex noise from the legacy random stream.
Arbitrary built-in density references and complete noise routers remain
outside this mode.

The implementation has not been replayed against the reference. Cached
volume behavior and floating-point bounds still need parity verification.

The authored `DensityEndIslandsSliceTest` replays four published direct
fixtures, including the named reference and inline function. For live
reference comparison, enable `--density-extended-slice` on the Java
oracle or the parity inventory tool and select the `density` probe.
The full probe contains other families, so its overall score includes
unimplemented cases. The End-specific published fixtures also include
the composed `type-end-islands-scaled` case, which the full replay can
check. Native and Vanilla execution for this change is pending.
