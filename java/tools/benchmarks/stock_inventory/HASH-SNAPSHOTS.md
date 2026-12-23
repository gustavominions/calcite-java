# empty hashed component snapshots

Follow-up to the combined stock inventory optimization. On that candidate's
separate JFR run (150,000 pairs x3), the HashedStack constructor still accounted
for ~330 MB weighted allocation samples and 13 execution samples. In the common
case without an added or removed component patch, copying empty linked
collections and wrapping them for each hashed stack is unnecessary.

Reuse the private immutable empty map/set with the same backing collection types,
preserving the prior empty-map null lookup and immutable clear behavior. Nonempty
collections still use their original copied insertion-ordered map/set and wrappers.
Bounds, component validation, decoding, and prediction meaning are unchanged.

Repeat the same ordinary eight-owner valid-click benchmark documented in
[README.md](README.md), on CPU 5, Microsoft OpenJDK 21.0.13.1+2-LTS,
`-ea -Xms256m -Xmx512m`, without JFR during timing.
C is the previous combined candidate for each branch; D adds only this
constructor change. ABBA, two fresh JVMs for each variant, each warmed with
200,000 pairs and measured for four rounds of 400,000 pairs.

All 32 timed outputs have 25,008 packets, 5,151,648 body bytes and the same
framed-output SHA-256 `dfe29dcfb2be5db07c385ae0731e720655b4123ec8ef907e54b9679983cdd2a4`.
All four separate 8,192-pair traces (520 bodies, 107,120 body bytes) compare
byte-for-byte, including prior traces, SHA-256
`b9aec453ac5d2facbf6a8d1989f57f5d1c690f6ac9ccd4da80d937415e626c88`.
New snapshot test checks detachment from empty and populated inputs, linked
iteration order, existing immutable behavior and legitimate ordinary prediction
round-trip bytes. Existing 3,370-row stock item regression also passes.

## java-port 05817dcc + C

| candidate | median ms | range ms | median B/pair | range B/pair |
|---|---:|---:|---:|---:|
| C | 917.799 | 869.289–1090.877 | 5229.40 | 5229.4–5229.4 |
| D | 911.515 | 787.021–1195.868 | 4063.35 | 4004.8–4121.8 |

Raw times (ms), first fork / second fork:

- C: 1072.338, 877.461, 1090.877, 869.289 / 929.212, 906.387, 1049.274, 876.099; allocation 5229.4 / 5229.4 B/pair.
- D: 1044.311, 847.693, 1040.092, 839.197 / 1195.868, 960.527, 787.021, 862.503; allocation 4004.9 / 4121.8 B/pair.

Additional allocation reduction 22.30%; median elapsed time reduction 0.68%. The elapsed-time change is negligible and the ranges overlap; no speedup claim.

## perf-hot-paths e0d63994 + C

| candidate | median ms | range ms | median B/pair | range B/pair |
|---|---:|---:|---:|---:|
| C | 922.218 | 792.643–1253.381 | 5129.45 | 4946.5–5312.4 |
| D | 815.385 | 723.013–1170.658 | 4046.35 | 3905.5–4187.2 |

Raw times (ms), first fork / second fork:

- C: 1021.726, 945.475, 1253.381, 945.386 / 899.050, 799.747, 842.497, 792.643; allocation 5312.4 / 4946.5 B/pair.
- D: 822.885, 723.013, 733.384, 731.795 / 1170.658, 890.895, 807.884, 864.662; allocation 3905.5 / 4187.2 B/pair.

Additional allocation reduction 21.12%; median elapsed time reduction 11.58%. Elapsed-time ranges overlap, so this is a scoped median observation.

These are additional within-branch measurements, not a whole server TPS result or directly additive elapsed-time percentages.
