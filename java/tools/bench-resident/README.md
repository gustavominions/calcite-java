# resident entity lookup

Use two JDK 21 builds that include the normal resources. Run the same driver on both. For example, on Linux, pick an idle allowed CPU, then run:

```sh
taskset -c 2 ./compare.sh ../baseline/java/target/jdk-build/classes ../candidate/java/target/jdk-build/classes
```

One chunk is loaded from an Anvil entity file with 32 pigs and 32 dropped stacks. Each independent JVM warms up with 24,576 lookups, then performs 16,384 lookups with the same ID sequence. JVM startup, storage and warmup are outside the timed window. The driver samples calling-thread allocation and CPU separately from elapsed time. The rolling checksum covers identity, type, flags, x and health; it does not establish byte parity of unrelated state.

This is a narrow ID lookup benchmark, not a server tick or plugin dispatch benchmark. Smaller populations and different entity families can give different results.
