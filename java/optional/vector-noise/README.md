# optional JDK 21 vector noise run evaluator

This opt-in experiment uses Java's JDK 21 incubating Vector API.
The normal server/build/test jar remains standard Java 21, without
a compile or run dependency on this module. This directory is not
part of the normal Maven or shell build.

After building the core classes with the ordinary full JDK 21
build, compile this single provider separately (examples from
`java/`):

```sh
mkdir -p target/vector-noise
javac -source 21 -target 21 --add-modules jdk.incubator.vector \
  -cp target/jdk-build/classes -d target/vector-noise \
  optional/vector-noise/src/main/java/calcite/world/Jdk21NoiseVolumeVectors.java
```

For an explicitly selected experimental launch:
```sh
java --add-modules jdk.incubator.vector \
  -Dcalcite.referenceNativeNoiseVectors=true \
  -cp target/jdk-build/classes:target/vector-noise calcite.ServerMain
```

Use the platform classpath separator (`;` on Windows in place of
`:`) and the usual server arguments. No special HotSpot flags,
preview releases, native libraries or global module selection are
required. The optional class uses the same application classloader
as the core, not a plugin loader. With no property, no resolved
module, no compatible provider class, or preferred vector width
below 256 bits, the ordinary scalar route stays selected. The
separate rejected cell-rectangle experiment takes precedence and
cannot be combined with this evaluator.

For proofs and diagnostic properties, see
[the exact source and native proof](../../docs/JAVA-NATIVE-NOISE-VECTOR-RUN.md).
The flag remains false by default: isolated measurements did not
establish a robust benefit and the broad workload regressed. This
is an exact optional source-reference evaluator, not a recommended
performance setting.
