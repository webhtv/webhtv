# Java and QuickJS WASM runtime

`chicory-runtime-android.jar` is the pure Java interpreter built from FongMi/chicory
`6bc7cf8bb6c1a8284d8346c32ea32a15c526d096`, with no external runtime dependencies.
The matching standalone Java API sources are adapted from FongMi/quickjs-wrapper
`158870281180f7dff4ec7da925cad4fe2d6a412b` into `com.github.catvod.wasm` in catvod.
The JAR contains Chicory APIs; WebHTV builds `WasmRuntime` from those source files.
The lock records exact artifact, source, license, limits, machine-verified
adapted Java source digests (`adapted_java_sha256` for the eight files in
`catvod/src/main/java/com/github/catvod/wasm`), and a manually recorded
upstream reference digest table (`upstream_java_reference_sha256_manual`).
`scripts/verify_wasm_runtime.py` machine-verifies the JAR, licenses, and
`adapted_java_sha256`, and does not verify the manual upstream reference table
against local adapted sources.

The bundled JAR was reproduced from the pinned source with:

```sh
./gradlew --project-dir vendor/chicory/android-runtime --no-daemon --no-configuration-cache clean jar verifyPortableRuntime
```

SHA-256: `48d61c7a0a7830eddbf20f3cd5fd14862b030260d7f4814a450b5afdbd143d90`.
Licenses: FongMi API adaptation MIT; Chicory Apache-2.0, also embedded in the JAR.
No QuickJS replacement or additional native library is bundled.

Java spiders use an owner-bound runtime:

```java
WasmRuntime runtime = wasm();
try (WasmRuntime.Module module = runtime.compileTimed(1000, bytes);
     WasmRuntime.Instance instance = runtime.instantiate(module)) {
    Object[] result = instance.callTimed(1000, "add", 19, 23);
}
```

Every module, instance, and independent resource is closeable. Spider retirement
closes the owner even if an external `destroy()` skips `super` or throws.
`cancel()` can interrupt active interpreter work from another thread. Timeouts
and cancellation are cooperative; Java host callbacks must bound their own I/O.
Java numeric arguments use Integer/Long/Float/Double for i32/i64/f32/f64.

Existing QuickJS 3.2.3 spiders have a synchronous global `wasm` API:

```js
const instance = wasm.instantiate(new Uint8Array(moduleBytes), {env: {increment: x => x + 1}}, {timeoutMs: 1000});
try {
    const answer = instance.call("run", 41);
    instance.write(0, new Uint8Array([7, 8]));
    const copy = instance.read(0, 2);
    const previousPages = instance.grow(1);
} finally { instance.close(); }
```

`exports` contains function signatures; `call` returns undefined, one scalar, or
an array for multiple results. `byteLength` reports current linear memory size.
ArrayBuffer and typed-array/DataView inputs copy only their selected byte range.
`SharedArrayBuffer` and typed-array/`DataView` views backed by `SharedArrayBuffer`
are rejected with `TypeError` before byte copy or host dispatch.
Memory reads return copies; writes copy back explicitly. There is no shared
`Memory.buffer`, zero-copy mapping, streaming loader, or full WebAssembly JS API.
The JS bridge accepts numeric function imports and function/memory exports.
Other import/export kinds and reference-value JS signatures fail explicitly.
Shared memory is rejected at compile time, and SIMD is rejected by the Java API.
Unsupported engine proposals fail compilation instead of reporting fake success.

Java limits: 16MiB/module, 32MiB module total, 4096 handles, 64MiB/memory,
128MiB total memory, table and GC budgets inherited from the pinned API.
QuickJS additionally limits 64 instances/context, 16MiB/copy, and 1–30000ms
per compile/instantiate/call (default 1000ms). Closing a context releases JS
callbacks on its owner thread; each context uses unique session identifiers.

Verify publication: `python3 scripts/verify_wasm_runtime.py`.
Behavior tests: `:catvod:testDebugUnitTest --tests com.github.catvod.wasm.WasmRuntimeIntegrationTest`.
The standalone Android entry point is `com.fongmi.android.tv.runtime.WasmQuickJsDeviceTest`
with arguments: existing wrapper3.2.3 native library, `wasm.js`, real WASM fixture JS.
Build/device evidence is recorded by the C-TV-RUNTIME-MODULES task; minSdk24
compile/desugar checks and actual API28 runtime smoke are separate claims.
