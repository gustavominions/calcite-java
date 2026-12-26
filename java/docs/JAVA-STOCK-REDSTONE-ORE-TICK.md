# Redstone ore random tick

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` class table has exactly two RedStoneOreBlock owners, normal and deepslate. Its selected random tick extinguishes lit state using flags 3, while unlit is a no-op. No random draw, drop, or destruction event. The reference compiles the actual fast-flag initialization and tick branch against a narrow mock and emits four exact state/action rows; `--owners` enumerates the generated native type table.

The Java production selected-tick owner handles all four registered states before generic ticks. The real held stock factory regression exercises four initial states, explicit lit fixture writes, 8 selected callbacks with rejecting RNG, two ordered flags3 publications, 9-to-0 actual block lighting, no loot/destruction event, and cold Anvil states. No claim for player or entity ignition, which is a different source path; selected callbacks are not a full native random scan replay.
