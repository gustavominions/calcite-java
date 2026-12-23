# LZ4 native unsigned offset table experiment (not merged)

Native calx_lz4.c uses a 16-bit table of relative offsets, guaranteed
bounded by the 65,536-byte block and the 12-byte search limit. The Java
candidate uses char[] instead of int[], with unchanged search/match order.
The eight exact native LZ4 writer witnesses all pass. The supplied synthetic
NBT corpus has 24 streams spanning raw, periodic and mixed payloads; each
stream is reopened and all encoded streams contribute to the same digest.

Six alternating JDK 21 forks, CPU 8, 256 MiB heap, five warmups and
eight samples per fork, current-thread CPU and allocation:

| variant | median CPU | median allocation | compressed corpus SHA256 |
| --- | ---: | ---: | --- |
| original | 3.397 ms | 4,576,968 B | 4cbe71d88e7690836199d3c08f048a85ed3d5f5828aed201e6395c3a1ae9b265 |
| char offsets | 5.467 ms | 4,183,868 B | 4cbe71d88e7690836199d3c08f048a85ed3d5f5828aed201e6395c3a1ae9b265 |

This candidate reduces allocation by 8.6% but is slower in the measured
workload. Retain the existing int[] layout in production. For reproduction change the LZ4 hash table to char[], use a char zero for Arrays.fill, and cast the three block-relative offsets to char at assignment; leave all other operations unchanged.
