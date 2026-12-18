#!/usr/bin/env python3
"""Regression vectors for raw-byte (modified UTF-8) compound ordering."""
import struct
import sys
import unittest

sys.dont_write_bytecode = True
from oracle_unordered import normalize_vanilla_blobs, sorted_registry_contents


def u16(n):
    return struct.pack(">H", n)


def i32(n):
    return struct.pack(">i", n)


def entry(tag, name, payload):
    return bytes([tag]) + u16(len(name)) + name + payload


def compound(*entries):
    return b"".join(entries) + b"\0"


def record(identifier, tag, payload):
    return i32(len(identifier)) + identifier + bytes([tag]) + payload


def frame(*records):
    return i32(len(records)) + b"".join(records)


class UnorderedTest(unittest.TestCase):
    def test_modified_utf8_orders_the_noncanonical_null_after_ascii(self):
        plain = entry(1, b"z", b"\x04")
        nul = entry(1, b"\xc0\x80", b"\x05")  # Java's DataOutput.writeUTF encoding of U+0000
        supplementary = entry(1, b"\xed\xa0\xbd\xed\xb8\x80", b"\x06")  # U+1F600, two surrogate encodings
        original = frame(record(b"minecraft:test", 10, compound(supplementary, nul, plain)))
        expected = frame(record(b"minecraft:test", 10, compound(plain, nul, supplementary)))
        self.assertEqual(sorted_registry_contents(original), expected)
        self.assertEqual(sorted_registry_contents(expected), expected)

    def test_compound_inside_lists_and_keeps_list_and_registry_order(self):
        a = entry(1, b"a", b"\xa1")
        z = entry(1, b"z", b"\xff")
        middle = entry(1, b"m", b"\x99")
        unsorted_list = b"\x0a" + i32(2) + compound(z, a) + compound(middle)
        sorted_list = b"\x0a" + i32(2) + compound(a, z) + compound(middle)
        other = record(b"minecraft:a", 11, i32(3) + i32(4) + i32(-7) + i32(2))
        original = frame(record(b"minecraft:z", 9, unsorted_list), other)
        expected = frame(record(b"minecraft:z", 9, sorted_list), other)
        self.assertEqual(sorted_registry_contents(original), expected)

    def test_raw_primitive_bits_are_preserved(self):
        output = frame(record(b"minecraft:tag", 10, compound(entry(6, b"nan", bytes.fromhex("7ff8000000000001")),
                        entry(7, b"empty", i32(-1)))))
        expected = frame(record(b"minecraft:tag", 10, compound(entry(7, b"empty", i32(-1)),
                        entry(6, b"nan", bytes.fromhex("7ff8000000000001")))))
        self.assertEqual(sorted_registry_contents(output), expected)

    def test_bad_input_rejected(self):
        for broken in (b"", i32(0) + b"x", frame(record(b"minecraft:v", 15, b"")),
                       frame(record(b"minecraft:v", 8, u16(9) + b"short"))):
            with self.subTest(data=broken), self.assertRaises(ValueError):
                sorted_registry_contents(broken)

    def test_normalization_is_explicit_and_not_generic(self):
        blobs = [b"x"]
        self.assertIs(normalize_vanilla_blobs("math", False, blobs), blobs)
        with self.assertRaisesRegex(ValueError, "undefined for math"):
            normalize_vanilla_blobs("math", True, blobs)


if __name__ == "__main__":
    unittest.main()
