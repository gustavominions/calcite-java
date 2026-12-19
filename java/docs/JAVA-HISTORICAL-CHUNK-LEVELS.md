# Historical chunk levels

HistoricalChunkStages exposes selected chunk-root migrations without changing
DataVersion. For source versions 1624–2831 and targets below 2832, the Level
slice covers status names, village starts and references, lighting flag removal,
256-column biome expansion, structure reference counts and packed storage
alignment (1905, 1911, 1920, 1961, 2202, 2211 and 2527).

For source versions 2832–2842 and targets through 2843, the layout slice lifts
Level fields into the root at 2842 and collects neighboring ticks at 2843.
It follows the original typed-read conditions when renaming fields.

These slices cover chunk-level fields. Entity, block-entity, palette, biome,
structure and item migrations require their own typed stages. In particular,
the 2832 height/biome conversion and the 2970 configured-structure conversion
remain unsupported here. The entry point rejects requests spanning those
boundaries. These stages do not enable live region upgrades.
