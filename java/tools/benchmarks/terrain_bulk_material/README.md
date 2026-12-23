# compact permutation and bulk material rows

Port the byte permutation table already used on java-port: 256-byte
payload instead of 1,024 bytes per lattice; every lookup remains unsigned.
Store proven solid 4x8x4 tiles as contiguous rows, skip already initialized
sky, and retain the exact X/Z/descending-Y visit order for ambiguous
aquifer states. Material-only path; raw density and callbacks unchanged.

Validation: four independent noise goldens; 9,994,240 raw dense-grid
float matches; 11 complete chunk hashes including 77 ordered fluid marks;
all 83 sealed terrain cases against Calx 3184491e.

Persistent two-case A/B/C, one pinned logical CPU, JDK21, 512 MiB heap,
30 warm and 60 measured sweeps per fork, 3 alternating forks, exact golden
checks before and after. CPU medians base 61.833 ms, byte 51.667 ms,
byte+bulk 49.167 ms; wall medians 62.497, 52.276, 49.662 ms.
The integrated median wall reduction was 20.54%, but bulk incremental
ranges overlap; no independent latency or server TPS claim.
