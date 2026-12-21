# Exact-size block entity packet encoding

For a chunk with block entities, encode its update tags once. Check the
same per-tag and aggregate quotas in the same order, then allocate one
buffer for the exact wire size. The existing no-entity encoder is unchanged.
The NBT reader and writer are unchanged. The differential test includes
old stream bytes with signed fields, UTF keys/text, NUL, surrogate pairs,
a noncanonical floating-point value, and exact exceptions for invalid UTF
and NBT or too-large packets.

Re-encoding the same saved-loaded lit sign packets 300 times per round:
three interleaved paired JVM forks on CPU 3, Linux, OpenJDK 21.0.13.1, 192 MiB
heap, median of fork medians, rounds 10–24. Exact digest unchanged:
`5bbf3e9b64645a433ac6b50b940444d8bca38a451f9bdc54bc58b900c0504be8`.

This encoder-only build took 39.04 → 10.48 µs thread CPU and 79.38 → 15.37 µs
elapsed per resend; allocations fell from 505,024 to 157,568 bytes. The
combined build with the separate snapshot optimization reproduced the CPU
and allocation reductions. The untouched no-entity encoder allocated the
same 157,088 bytes in the combined test. These are packet serializations,
not measurements of live TPS, compression, or a complete load-to-send
round trip. Reproduce with the shared `SavedChunkLightPublishBench` by passing
`entities resend` after the temporary directory argument.
