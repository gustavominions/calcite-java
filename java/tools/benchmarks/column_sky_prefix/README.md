# omit certified air from stock overworld base columns

The published stock terrain graph already proves an unblended Overworld
4×8×4 tile is air above both its actual aquifer skip plane and the finite
nonincreasing horizontal main-prefix threshold. The base-column material
route used to evaluate all 384 Y values anyway. A column needs only its
one, two or four incident horizontal corners, according to alignment.
Verify the upper range endpoint, actual nonnegative slope factor and
strict conservative prefix bound at each incident corner; binary-search
the first aligned Y plane where the bound holds for all of them. The
retained density prefix includes that boundary plane for the preceding
interpolation cell, in its original X/Z/Y float order. Above that plane
the aquifer returns unmarked air, and no heightmap is updated there.
There are no sample caches and no cross-thread state. Raw density output,
Amplified, explicit legacy overrides, blending, callbacks and unsupported
volumes retain the original route. The public base columns retain their
full original height and state array.

Calx 3184491e, JDK 21, perf-hot-paths f53ee412 reference: 83/83 sealed
terrain cases exact. The regression examines 560 full, short, partially
clipped and near-border Overworld columns across seven seeds, checking
41,624 retained raw float values and 42,600 independently sampled,
nonpositive, unmarked-air suffix values. 209 columns are wholly sky;
109 keep their complete original density evaluation.

CPU 6, 2,048 warm-up and 4,096 measured full-height unrelated production
Overworld columns per process, three alternating A/B pairs; all outputs
hash c1ad6df49f90ad0e. Median CPU 1994.43 → 1588.73 ms (-20.34%).
The per-column allocation was 54,202 → 52,797 bytes. The separate
unprofiled sealed amplified-origin + overworld-origin A/B on the same
f53 baseline (150 warm-up, 60 measured, three forks per version) had
CPU medians 27.00 → 23.50 ms in the initial set, but 25.00 → 26.83 ms
with order reversed. All six forks combined: 25.25 → 25.08 ms, within noise.
Only the full-height column workload has a confirmed CPU reduction. This is
not a measured terrain-pair gain or a server TPS result.
