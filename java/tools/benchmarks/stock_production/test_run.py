import struct
import tempfile
import unittest
from pathlib import Path

from run import EXPECTED, FIELDS, READY, SERVER_PROPERTIES, compare, parse_witness, positions, server_environment


class GateTests(unittest.TestCase):
    def setUp(self):
        self.before = {"the_end/region": set(), "the_end/entities": set(), "the_end/poi": set()}
        self.after = dict(self.before, **{"the_end/region": EXPECTED.copy()})
        self.ok = {where: (READY, *("0"*64 for _ in FIELDS)) for where in EXPECTED}

    def test_server_is_loopback_with_online_authentication(self):
        properties = dict(line.split("=",1) for line in SERVER_PROPERTIES.splitlines())
        self.assertEqual(properties["server-ip"],"127.0.0.1")
        self.assertEqual(properties["online-mode"],"true")

    def test_child_environment_has_no_inherited_credentials_or_overrides(self):
        with tempfile.TemporaryDirectory() as folder:
            env = server_environment(Path(folder))
        self.assertEqual(set(env),{"PATH","HOME","TMPDIR","LANG"})

    def test_same_footprint_and_witness(self):
        result = compare(self.ok,self.ok,self.before,(self.after,self.after),"the_end",(True,True))
        self.assertTrue(result["equivalent"])

    def test_rejects_missing_and_payload_differences(self):
        right = self.ok.copy()
        x,y = sorted(EXPECTED)[:2]
        right[x] = ("missing",)
        right[y] = (READY,"3"*64,*right[y][2:])
        result = compare(self.ok,right,self.before,(self.after,self.after),"the_end",(True,True))
        self.assertFalse(result["equivalent"])
        self.assertEqual(result["field_mismatches"]["blocks"],[y])
        self.assertEqual(result["shared_full_lit"],24)

    def test_extra_proto_or_unverified_sidecar_never_timable(self):
        extra = dict(self.after, **{"the_end/region": EXPECTED | {(72,-52)}})
        side = dict(self.after, **{"the_end/entities": {(66,-66)}})
        for other in (extra,side):
            result = compare(self.ok,self.ok,self.before,(other,other),"the_end",(True,True))
            self.assertFalse(result["equivalent"])

    def test_unclean_shutdown_rejected(self):
        result = compare(self.ok,self.ok,self.before,(self.after,self.after),"the_end",(True,False))
        self.assertFalse(result["equivalent"])
        self.assertIn("native: clean shutdown not verified",result["reasons"])

    def test_incomplete_or_repeated_witness_refused(self):
        rows = ["\t".join((str(x),str(z),*payload)) for (x,z),payload in self.ok.items()]
        self.assertEqual(parse_witness("\n".join(rows)),self.ok)
        for bad in (rows[:-1],rows+[rows[0]],["bad"]):
            with self.assertRaises(ValueError):
                parse_witness("\n".join(bad))

    def test_headers_on_negative_regions(self):
        with tempfile.TemporaryDirectory() as folder:
            region = Path(folder)
            slots = [0]*1024
            slots[32+2] = 0x201
            (region/"r.2.-2.mca").write_bytes(struct.pack(">1024I",*slots))
            self.assertEqual(positions(region,strict=True),{(66,-63)})
            (region/"r.2.-3.mca").write_bytes(b"")
            self.assertEqual(positions(region,strict=False),{(66,-63)})
            with self.assertRaises(ValueError):
                positions(region,strict=True)


if __name__ == "__main__":
    unittest.main()
