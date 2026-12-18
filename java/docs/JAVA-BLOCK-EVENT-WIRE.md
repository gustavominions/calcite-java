# Block-event packet and per-step effect order, protocol 779

`PlayBlockEventPacket` implements clientbound `block_event` (8): a packed
signed block position, two unsigned bytes, and the block registry ID (not a
block state or block entity ID). The encoder bounds positions and registry
IDs. `fromHeard` explicitly narrows an accepted native event's two argument
integers; decoded packets preserve the exact unsigned bytes.

The detached projection takes steps separately, as the original
`Network.flush_level_work` does after every block event. A drop carries the
number of earlier *projected* heard effects: the original `make_drops` sends
up to each recorded offset before processing that drop, then drains the
remaining effects. The implementation preserves that interleaving and rejects
decreasing or out-of-range offsets. Its scope is existing entity-spawn and
positional sound packets and the new block-event packets only. The owner still
decides affected players, what should actually run, and how other effects are
ordered. No live queue, sound policy, redstone, note playback, chest effects,
piston/drop ownership or gameplay mutation is activated.

## Native and official evidence

The native reference builds a tiny disposable block-level adapter; original
`play_note`/`note_block_event`, `start_open`/`stop_open`, and piston
`check_if_extend`/`trigger_event` run unchanged against it. It captures the
actual original block and companion-sound writers. A solid block above the
note prevents the queue entry. Chest counts 1, 2, 1 and 0 are preserved; only
first-open and last-close include sounds. Two actual piston hooks run in
order. The second asks the adapter to drop a torch before its sound and
block event. The adapter records that request with its heard offset, not an
allocated native network entity. The Java test verifies the order with an
explicit test-supplied item spawn, including the official order invariant
documented by the pinned original `test.play_hostile_world.piston_block_event_order`.
That larger original network test is not rerun by this fixture.

Run this from a separate writable upstream checkout at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` with the pinned Calx toolchain:

```sh
python3 /path/to/java/tools/reference/build-block-event-native-fixture.py "$PWD"
calx build src/block_event_wire_notes.calx -o /tmp/block-event-notes
calx build src/block_event_wire_pistons.calx -o /tmp/block-event-pistons
{ /tmp/block-event-notes && /tmp/block-event-pistons; } > /tmp/block-event-wire-779.txt
```

The fixture is split and uses debug compilation to fit limited memory; the
generated adapter is derived from pinned trait signatures and does not change
upstream implementation files. The checked file SHA-256 is
`06eb73a139394bb3e0c3757cdb93197757acf73bae93f37499a4aa04375ffa38`.

From the Java project, run `./build.sh test`. Mojang's stock 26.4.1 codecs
independently decode and re-emit all 8 block packets and 5 companion sounds
exactly, with actual registry names and correct position, pitch, and event
flags. The check reads a local checksum-verified official bundle only:

```sh
python3 tools/check-vanilla-block-event-wire.py --bundle /path/to/official-server.jar --jdk25 /path/to/jdk-25
```

With a JRE, add `--ecj /path/to/ecj.jar`. No Mojang resource is included
in the overlay.
