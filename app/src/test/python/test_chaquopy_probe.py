import json
import os
import tempfile
import unittest

from chaquopy_probe import run


class ChaquopyProbeTest(unittest.TestCase):
    def test_stdlib_and_read_only_attach_contract(self):
        with tempfile.TemporaryDirectory() as directory:
            result = json.loads(run(
                os.path.join(directory, "capture.db"),
                os.path.join(directory, "brain.db"),
            ))
        self.assertTrue(result["ok"], result.get("error"))
        self.assertEqual(result["attached_rows"], 1)
        self.assertTrue(result["capture_read_only"])
        self.assertTrue(result["query_only"])
        self.assertTrue(all(result["imports"].values()))


if __name__ == "__main__":
    unittest.main()
