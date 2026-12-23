# monotone stock sky floor

Only the pinned modern unblended Overworld graph qualifies. Node 542 is
quarter-negative of the Y gradient plus fixed X/Z terms multiplied by the
fixed factor 539, then times four. With a finite nonnegative factor, it is
nonincreasing as Y increases. The native tight noise bound in noise.calx
gives each smeared octave at most 2.002 + 3e-7*fudge; the stock old
lower/upper FBM amplitudes sum below one, so 2.01 conservatively covers
stack rounding and the clamped blend. The top plane bounds the lower
range-selector endpoint; once all 25 corners are below -2.01 the branch
is negative, the cave minimum and negative top slide cannot introduce
positive density. Only rows above the actual aquifer sky floor are skipped.
The original exact corner classifier remains for every unproved tile.

301 admitted volumes from six seeds and ordinary/border coordinates;
114,475 independently evaluated main corners were negative. 11 complete
chunk hashes and all 83 native sealed terrain cases matched.

Integrated existing cave kernel + box proof + encoder, same exact pair
150 warm/60 measured ×3 alternating forks: CPU median 29.667 → 26.000ms
(-12.36%); wall29.961 → 26.217ms (-12.50%). All three candidate forks
faster than all three base forks; no change to raw density API or TPS claim.
