#!/usr/bin/env python3
"""Translate Calcite's generated 26.4.1 packet-ID arrays to a Java immutable lookup."""
import json
import re
import sys
from pathlib import Path

PIN = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
STATES = ["Handshake", "Status", "Login", "Configuration", "Play"]

def generate(text: str) -> str:
    version = int(re.search(r"pub const PROTOCOL_VERSION: i32 = (\d+)", text).group(1))
    if version != 779:
        raise SystemExit(f"refusing unexpected Minecraft protocol {version}")
    pieces = re.split(r"State\.(\w+)\s*=>\s*\{", text)
    lists = {}
    for name, body in zip(pieces[1::2], pieces[2::2]):
        a, b = re.findall(r"return\s+(\[[^]]*\])", body)
        lists[name] = (json.loads(a), json.loads(b))
    if list(lists) != STATES:
        raise SystemExit(f"unexpected packet state list: {list(lists)}")
    generated = [
        "package calcite.wire;", "", "import java.util.List;", "import java.util.Objects;", "",
        "/** Packet IDs from the pinned upstream registry; a name's index is its ID. */",
        "public final class PacketRegistry {",
        f'    public static final String UPSTREAM_COMMIT = "{PIN}";',
        "    public enum Direction { SERVERBOUND, CLIENTBOUND }",
        "    private PacketRegistry() {}", "",
    ]
    for state in STATES:
        for which, names in enumerate(lists[state]):
            if len(names) != len(set(names)):
                raise SystemExit(f"duplicate packet name in {state}: {names}")
            direction = ["SERVERBOUND", "CLIENTBOUND"][which]
            generated.append(f"    private static final List<String> {state.upper()}_{direction} = List.of(")
            for i in range(0, len(names), 5):
                row = ", ".join(json.dumps(n) for n in names[i:i + 5])
                generated.append("            " + row + ("," if i + 5 < len(names) else ""))
            generated.append("    );")
    generated.extend([
        "", "    public static List<String> names(MinecraftProtocol.State state, Direction direction) {",
        "        Objects.requireNonNull(direction);",
        "        return switch (state) {",
    ])
    for state in STATES:
        g = state.upper()
        generated.append(f"            case {g} -> direction == Direction.SERVERBOUND ? {g}_SERVERBOUND : {g}_CLIENTBOUND;")
    generated.extend([
        "        };", "    }", "",
        "    public static int id(MinecraftProtocol.State state, Direction direction, String name) {",
        '        return names(state, direction).indexOf(name.startsWith("minecraft:") ? name.substring(10) : name);',
        "    }", "",
        "    public static String name(MinecraftProtocol.State state, Direction direction, int id) throws ProtocolException {",
        "        List<String> stateNames = names(state, direction);",
        '        if (id < 0 || id >= stateNames.size()) throw new ProtocolException("Received unknown packet id " + id);',
        "        return stateNames.get(id);", "    }", "}", "",
    ])
    return "\n".join(generated)

if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("usage: generate-wire-table.py UPSTREAM_IDS_CALX OUTPUT_JAVA")
    Path(sys.argv[2]).write_text(generate(Path(sys.argv[1]).read_text()))
