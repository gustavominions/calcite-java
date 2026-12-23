# Carver invariant arrays (experiment, not merged)

Native carver_fast.calx at 5560a62e hoists normalized samples inside an
ellipsoid. The Java candidate caches the Z squares and, for the first
eligible XZ column, the normalized Y samples and squares (cave up to 64
Y rows, canyon up to 128), using the original arithmetic and comparison
order. Path-owned arrays are reused; out-of-range and exceptional custom
parameters use the original scalar loop. The native fixture SHA256 and
all generated mask bytes match.

Six alternating JDK21 forks, 256MiB heap, CPU affinity 8, four warmups
and eight measured fixture replays per fork:

| variant | median CPU | median allocation |
| --- | ---: | ---: |
| original | 8.108 ms | 793,224 B |
| cached invariants | 9.778 ms | 645,244 B |

SHA256 both: 601379ec2095dcff9d8b97c96ba3b07295368e9b0953547f6603a0a53c2b45ca.
The allocation reduction is 18.7% but the measured CPU median is 20.6%
higher. Keep the original loop until a faster equivalent candidate is
demonstrated (the benchmark can be reused for future candidates).
