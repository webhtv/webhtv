import tempfile
import unittest
from pathlib import Path


class RuntimeExtensionsTest(unittest.TestCase):
    def test_cryptography_aesgcm_round_trip_and_rejects_tampered_tag(self):
        from cryptography.exceptions import InvalidTag
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM

        key = bytes(range(32))
        nonce = bytes(range(12))
        plaintext = b"WebHTV runtime extension fixture"
        aad = b"site=fixture"
        cipher = AESGCM(key)
        encrypted = cipher.encrypt(nonce, plaintext, aad)

        self.assertEqual(plaintext, cipher.decrypt(nonce, encrypted, aad))
        tampered = encrypted[:-1] + bytes([encrypted[-1] ^ 1])
        with self.assertRaises(InvalidTag):
            cipher.decrypt(nonce, tampered, aad)

    def test_pywasm_executes_an_imported_function_and_returns_42(self):
        import pywasm

        wasm = bytes.fromhex(
            "0061736d010000000108026000006000017f020c0103656e76047a65726f000003020101070a0106616e7377657200010a080106001000412a0b"
        )
        calls = []
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "answer.wasm"
            path.write_bytes(wasm)
            runtime = pywasm.load(str(path), {"env": {"zero": lambda context: calls.append("called")}})
            result = runtime.exec("answer", [])

        self.assertEqual(42, result)
        self.assertEqual(["called"], calls)

    def test_pywasm_rejects_a_truncated_module(self):
        import pywasm

        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "truncated.wasm"
            path.write_bytes(b"\0asm")
            with self.assertRaises(Exception):
                pywasm.load(str(path), {})

    def test_pywasm_executes_numpy_backed_f32_sqrt(self):
        import pywasm

        wasm = bytes.fromhex(
            "0061736d010000000105016000017d03020100070a0106616e7377657200000a0a0108004300001041910b"
        )
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "f32sqrt.wasm"
            path.write_bytes(wasm)
            runtime = pywasm.load(str(path), {})
            result = runtime.exec("answer", [])

        self.assertEqual(3.0, float(result))
        self.assertEqual("numpy.float32", type(result).__module__ + "." + type(result).__name__)


if __name__ == "__main__":
    unittest.main()
