# Composed density transforms

`--density-extended-slice` enables detached density expressions in the
oracle and parity inventory. It adds nested spline, upscale, domain warp,
surface search, cache and blend handling alongside arithmetic and named noise.
The mode accepts direct roots without a settings override. It does not yet
resolve arbitrary built-in density references or complete noise routers.

The implementation has not been replayed against the reference. Cached
volume behavior and floating-point bounds still need parity verification.
