# Optional Play flight request (protocol 779)

The serverbound `player_abilities` body (0x28 plus one unsigned byte) requests
only flying. Pinned Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80` sets
`flying = (flags & 2 != 0) && mayFly` in the connection owner's simple Play
handler. All other bits are accepted but have no authority. The previously
admitted ability to fly, game mode, speed, position, posture, and any other
owned state cannot be set by this packet. The request does not emit an ability
reply.

A `PlayMotionBinding` owner must opt into this input explicitly. Existing
constructors and the default listener do not accept it. Only the normal
bounded Play ingress dispatches this route; it does not alter saved realm or
registry transition gates. Wrong opcode, truncation and extra bytes are
rejected before changing the movement snapshot (not to be confused with extra
bits inside the original flag byte).

The detached Calx fixture uses the actual pinned packet codec and extracts the
single original authority assignment. It enumerates all 256 byte values. The
Java test additionally combines each with both starting values of flying and
both trusted permission values (1,024 transitions). The official Mojang 26.4.1
codec independently accepts every row, reads the same request bit, and writes
only 0 or 2 (the original Calcite codec preserves the unused raw bits when
re-emitting a request). Its two canonical bodies are therefore directly equal
and 254 noncanonical bodies normalize; there is no rejection for unused bits.

The opt-in encrypted loopback loads independently verified synthetic profiles
and actual Anvil terrain. Only the Creative session with the authorized saved
0.5 movement-speed value can turn on flight and make a 30-block ascent. Clearing
its requested flight at that same speed reinstates the movement correction.
A Survival peer requesting every flag remains grounded and unchanged. A
Creative peer without the opt-in, and a peer appending data to the packet, are
individually rejected without affecting an unrelated verified player's stream.
There is no echo or world file write. This is not an authenticated production
client rollout or a speed benchmark.

To regenerate, copy the pinned source into a detached native build directory
with its `calx.toml` and `bench`, then run from the Java project:

```sh
python3 tools/reference/build-flight-ingress-native.py /path/to/pinned-calcite /path/to/native/src/flight_ingress_fixture.calx
(cd /path/to/native && calx build src/flight_ingress_fixture.calx -o flight-ingress-fixture && ./flight-ingress-fixture) > src/test/resources/calcite/wire/flight-ingress-779.txt
JAVA_HOME=/path/to/jdk21 CALCITE_TEST_REGISTRY_SNAPSHOT=/path/to/verified-registry ./build.sh test
python3 tools/check-vanilla-flight-ingress.py --bundle /path/to/official/server-26.4.1.jar --jdk25 /path/to/jdk25
```

Detached fixture SHA-256:
`030a1fa63ce05c530b81470687d2200b24cd598827bc8e06ee2ca7829dd12ed3`.
