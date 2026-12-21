package com.fongmi.android.tv.runtime;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.fongmi.chaquo.Loader;

import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

import androidx.test.runner.AndroidJUnit4;

@RunWith(AndroidJUnit4.class)
public final class PythonRuntimeExtensionDeviceTest {

    @Test
    public void cryptographyAndPywasmExecuteInPackagedPythonRuntime() {
        new Loader();
        Assert.assertTrue("Python runtime did not start", Python.isStarted());

        String source = """
                import importlib.metadata
                import os
                import tempfile

                from cryptography.exceptions import InvalidTag
                from cryptography.hazmat.primitives.ciphers.aead import AESGCM
                import numpy
                import pywasm

                assert importlib.metadata.version("cryptography") == "50.0.2"
                assert importlib.metadata.version("pywasm") == "1.0.8"
                assert importlib.metadata.version("numpy") == "1.26.2"

                key = bytes(range(32))
                nonce = bytes(range(12))
                aad = b"site=fixture"
                plaintext = b"WebHTV runtime extension fixture"
                cipher = AESGCM(key)
                encrypted = cipher.encrypt(nonce, plaintext, aad)
                assert cipher.decrypt(nonce, encrypted, aad) == plaintext
                damaged = encrypted[:-1] + bytes([encrypted[-1] ^ 1])
                try:
                    cipher.decrypt(nonce, damaged, aad)
                except InvalidTag:
                    pass
                else:
                    raise AssertionError("AES-GCM accepted a modified tag")

                int_wasm = bytes.fromhex(
                    "0061736d010000000108026000006000017f020c0103656e76047a65726f000003020101070a0106616e7377657200010a080106001000412a0b"
                )
                float_wasm = bytes.fromhex(
                    "0061736d010000000105016000017d03020100070a0106616e7377657200000a0a0108004300001041910b"
                )
                calls = []
                with tempfile.TemporaryDirectory(prefix="webhtv-python-smoke-") as directory:
                    integer_path = os.path.join(directory, "answer.wasm")
                    with open(integer_path, "wb") as module_file:
                        module_file.write(int_wasm)
                    integer_runtime = pywasm.load(
                        integer_path, {"env": {"zero": lambda context: calls.append("called")}}
                    )
                    assert integer_runtime.exec("answer", []) == 42
                    assert calls == ["called"]

                    float_path = os.path.join(directory, "f32sqrt.wasm")
                    with open(float_path, "wb") as module_file:
                        module_file.write(float_wasm)
                    float_result = pywasm.load(float_path, {}).exec("answer", [])
                    assert isinstance(float_result, numpy.float32)
                    assert float(float_result) == 3.0

                    malformed_path = os.path.join(directory, "truncated.wasm")
                    with open(malformed_path, "wb") as module_file:
                        module_file.write(bytes([0, 97, 115, 109]))
                    try:
                        pywasm.load(malformed_path, {})
                    except Exception:
                        pass
                    else:
                        raise AssertionError("pywasm accepted a truncated module")

                runtime_extension_result = ";".join(("cryptography=50.0.2", "pywasm=1.0.8", "numpy=1.26.2", "f32=3.0", "callbacks=1"))
                """;

        try (PyObject namespace = Python.getInstance().getBuiltins().callAttr("dict")) {
            Python.getInstance().getBuiltins().callAttr("exec", source, namespace);
            Assert.assertEquals(
                    "cryptography=50.0.2;pywasm=1.0.8;numpy=1.26.2;f32=3.0;callbacks=1",
                    namespace.callAttr("__getitem__", "runtime_extension_result").toString());
        }
    }
}
