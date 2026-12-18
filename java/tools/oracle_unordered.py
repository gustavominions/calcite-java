"""Canonical order for registry-content NBT blobs, matching Calcite's rig runner."""
import struct


FIXED = {0: 0, 1: 1, 2: 2, 3: 4, 4: 8, 5: 4, 6: 8}
ARRAY_WIDTH = {7: 1, 11: 4, 12: 8}
MAX_DEPTH = 512


class Reader:
    def __init__(self, data):
        self.data = data
        self.offset = 0

    def take(self, n):
        if n < 0 or n > len(self.data) - self.offset:
            raise ValueError(f"registry contents ends at {len(self.data)}, inside value at {self.offset}")
        start = self.offset
        self.offset += n
        return self.data[start:self.offset]

    def u8(self):
        return self.take(1)[0]

    def raw_length(self, fmt, n):
        raw = self.take(n)
        return struct.unpack(fmt, raw)[0], raw

    def payload(self, kind, depth):
        if depth > MAX_DEPTH:
            raise ValueError("registry compound exceeds comparator depth budget")
        if kind in FIXED:
            return self.take(FIXED[kind])
        if kind in ARRAY_WIDTH:
            n, raw = self.raw_length(">i", 4)
            return raw + self.take(max(0, n) * ARRAY_WIDTH[kind])
        if kind == 8:
            n, raw = self.raw_length(">H", 2)
            return raw + self.take(n)
        if kind == 9:
            inner = self.u8()
            n, raw_count = self.raw_length(">i", 4)
            out = bytearray([inner])
            out.extend(raw_count)
            if inner != 0:
                for _ in range(n):
                    out.extend(self.payload(inner, depth + 1))
            return out
        if kind != 10:
            raise ValueError(f"tag type {kind} at {self.offset}")
        entries = []
        while t := self.u8():
            n, raw = self.raw_length(">H", 2)
            name = self.take(n)
            entries.append((name, bytes([t]) + raw + name + self.payload(t, depth + 1)))
        out = bytearray()
        for _, whole in sorted(entries, key=lambda e: e[0]):
            out.extend(whole)
        out.append(0)
        return out


def sorted_registry_contents(blob):
    """Keep registry-entry order; sort the compound keys inside each entry by encoded NBT bytes."""
    r = Reader(blob)
    count, raw_count = r.raw_length(">i", 4)
    out = bytearray(raw_count)
    for _ in range(count):
        n, raw_n = r.raw_length(">i", 4)
        out.extend(raw_n)
        out.extend(r.take(max(0, n)))
        tag = r.u8()
        out.append(tag)
        out.extend(r.payload(tag, 0))
    if r.offset != len(blob):
        raise ValueError(f"{len(blob) - r.offset} bytes after the last registry entry")
    return bytes(out)


def normalize_vanilla_blobs(probe, unordered, blobs):
    """Only the upstream registry content probes declare unordered comparisons."""
    if not unordered:
        return blobs
    if probe != "registries":
        raise ValueError(f"unordered normalization is undefined for {probe}")
    return [sorted_registry_contents(blob) for blob in blobs]
