# Sky light layer storage

The Java sky-layer store adds the skylight-specific storage rules from
`world.light.Storage` at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
The section membership, saved layer queue, retention, notifications and
copy-on-write implementation is shared with the block-light store.

- The historical floor tracks the lowest Y of any allocated section.
  Each column separately tracks the exclusive top of remaining layers.
  Pending removal does not change the top until reconciliation.
- Missing layers below a tracked column's top read the bottom plane of
  the nearest layer above. Newly allocated layers below the top repeat
  that plane through all 16 slices. They otherwise initialize to full
  skylight for enabled columns, or darkness for disabled columns.
- Visible reads outside stored sky layers see full skylight regardless
  of the current enabled flag. The updating-side default above a column
  honors that flag. Previously published layers and column tops remain
  visible until the next publication.
- Queue data has packet priority, and retaining layers on unload affects
  packet data without making those layers visible again.

This is only the sky-specific nibble storage. The source and propagation
engine must still compute the correct writes. The public listener and
scheduler are unchanged.

## Exact storage verification

The executable test uses hand-selected gap/removal/enable cases and four
reproducible seeded traces. It compares keys, full bytes, exact callback
sets, stored heights, packet data and public/propagation-level queries to
the independently bundled Mojang 26.4.1 implementation. It scored
**1,191** mutations, **243** publications, **4,756** layer observations,
**1,859** height/column observations and **3,380** paired sky levels.
The canonical transcript SHA-256 is:

```text
1c273a8833502be55fdbdf2851720bcfe97fc874e72f29584b7c8ad2c3e9852b
```

The normal JDK 21 test requires no server or network. From `java/`, use
the original Mojang bundle and Java 25 for the independent comparison:

```bash
JAVA_HOME=/path/to/jdk21 tools/reference/verify-vanilla-sky-light-layers.sh \
  /path/to/vanilla-26.4.1-server.jar /path/to/java25/bin/java
```

The script verifies the pinned bundle SHA-1 and uses only temporary
extraction; it does not launch Minecraft. These storage checks do not
complete the original `light` probe.
