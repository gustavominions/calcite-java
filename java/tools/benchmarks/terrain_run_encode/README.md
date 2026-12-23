# terrain run encoding

Serialize the actual immutable flat Y/Z/X state order into primitive run
pairs rather than repeated coordinate-checked reads and pair objects.
No server packet or raw density logic changed. 1,523,712 synthetic encoded
cells including worst-case alternating runs matched the former writer byte
for byte. Six real chunks, 300 sweeps per process, exact digest equal:
CPU median 707.720 → 211.744 ms (3.34x encoder throughput),
allocation median 53,218,592 → 46,800,608 bytes. This is an encoder-only
benchmark, not world generation or TPS.

Pinned native pair (150 warm / 60 measured ×3): prior 35229cfd 30.833 ms,
encoder candidate 28.825 ms, native 10.665 ms; every sealed hash matched.
This report predates aquifer box integration and is not additive.
