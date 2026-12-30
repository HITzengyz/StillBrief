import json
from pathlib import Path
import tempfile
import unittest

from server import Plans, access_token, certificate, write_pair


class PairingTests(unittest.TestCase):
    def test_identity_survives_restart_and_rotation_is_explicit(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            token = access_token(root)
            Plans(root)
            self.assertEqual(token, access_token(root))
            updated = access_token(root, rotate=True)
            self.assertNotEqual(token, updated)
            (root/'token').unlink()
            with self.assertRaises(SystemExit):
                access_token(root)

    def test_pair_file_follows_certificate_when_address_changes(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            token = access_token(root)
            original = certificate(root, '127.0.0.1')[1]
            self.assertEqual(original, certificate(root, '127.0.0.1')[1])
            replacement = certificate(root, '192.0.2.1')[1]
            self.assertNotEqual(original, replacement)
            profile = dict(url='https://192.0.2.1', token=token, certificate=replacement)
            saved = write_pair(root, profile)
            self.assertEqual(profile, json.loads(saved.read_text()))
            self.assertNotIn('PRIVATE KEY', saved.read_text())
