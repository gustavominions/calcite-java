# noise permutation check

Compile this single benchmark against each candidate's Java 21 classes, run
with a fixed CPU affinity, the same JVM and heap, and alternate fresh JVMs.
The exact witness uses raw finite/signed-zero values and canonical NaN bits
because JIT NaN payload bits are not stable between even identical forks.
It includes both constructors, offsets, wraps, perlin and simplex, followed
by the next RNG draw. The timing is preconstructed 128-lattice sampling,
not server TPS or chunk throughput.
