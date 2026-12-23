# Static fluid faces

Native `fluid_faces.calx` (5560a62e, identical at 3184491e) has an
eight-bit face ID for each side of a stock collision shape and a 192×192
coverage bit matrix. The generator validates the native source and Java
movement-catalog SHA256 digests, then verifies every static state of a given
Java shape has the same native face tuple. It emits 336 packed tuples and
576 64-bit coverage words. Both movement and registry resource identity are
checked before enabling the table. The 52 offset-dependent states and all
unverified movement catalogs continue through the positional geometry path.

`StockFluidFaceTableTest` compares 677,376 static combinations (336² × 6)
directly against the original Java face geometry and checks the production
dispatch plus both argument orders of the moving-state fallback in two
different positions.

Benchmark: 100,000 seeded static wall queries across the 336 shapes,
same JDK 21, 256 MiB initial/max heap, CPU affinity 8, 5 warmups and
8 measurements per fork, A/B/B/A/A/B. Current-thread CPU and allocation:

| path | median CPU | median allocation | checksum |
| --- | ---: | ---: | --- |
| rectangle geometry | 46.705 ms | 133,590,576 B | a7d37b3bf859c98e |
| native static table | 0.533 ms | 56 B | a7d37b3bf859c98e |

87.7x CPU speedup in this static-query replay, with no per-query allocation
in the table path. Not a whole fluid simulation or server TPS result.
