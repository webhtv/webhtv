import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";
import test from "node:test";

const path = new URL("../../main/assets/js/lib/wasm.js", import.meta.url);
const source = fs.readFileSync(path, "utf8");

function createBridgeContext() {
    const calls = [];
    const context = { __wasm: (...args) => {
        calls.push(args);
        if (args[0] === "instantiate") return {value: {id:"session-1", exports:{add:{params:["i32","i32"],results:["i32"]}}}};
        if (args[0] === "call") return {value:[42]};
        if (args[0] === "read") return {value:new Uint8Array([7,8]).buffer};
        if (args[0] === "write") return {value:null};
        return {error:"RuntimeError", message:"instance is closed"};
    }};
    vm.createContext(context);
    vm.runInContext(source, context);
    return { context, calls };
}

test("copy bridge preserves a typed-array subrange and propagates host errors", () => {
    const { context, calls } = createBridgeContext();
    vm.runInContext("globalThis.instance = wasm.instantiate(new Uint8Array([99,0,97,115,109,88]).subarray(1,5));", context);
    assert.deepEqual([...new Uint8Array(calls[0][1])], [0,97,115,109]);
    assert.equal(vm.runInContext('instance.call("add",19,23)', context), 42);
    assert.throws(() => vm.runInContext("instance.grow(1)", context), /instance is closed/);
});

test("copy bridge rejects Uint8Array backed by SharedArrayBuffer before host dispatch", () => {
    const { context, calls } = createBridgeContext();
    assert.throws(
        () => vm.runInContext("wasm.instantiate(new Uint8Array(new SharedArrayBuffer(8)))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.throws(
        () => vm.runInContext("wasm.instantiate(new Uint8Array(new SharedArrayBuffer(8), 2, 4))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.equal(calls.length, 0);
    vm.runInContext("globalThis.instance = wasm.instantiate(new Uint8Array([0,97,115,109]).buffer);", context);
    assert.equal(calls.length, 1);
    assert.deepEqual([...new Uint8Array(calls[0][1])], [0,97,115,109]);
    assert.throws(
        () => vm.runInContext("instance.write(0, new Uint8Array(new SharedArrayBuffer(4)))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.equal(calls.length, 1);
});

test("copy bridge rejects DataView backed by SharedArrayBuffer before host dispatch", () => {
    const { context, calls } = createBridgeContext();
    assert.throws(
        () => vm.runInContext("wasm.instantiate(new DataView(new SharedArrayBuffer(8)))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.throws(
        () => vm.runInContext("wasm.instantiate(new DataView(new SharedArrayBuffer(8), 2, 4))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.throws(
        () => vm.runInContext("wasm.instantiate(new SharedArrayBuffer(8))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.equal(calls.length, 0);
    vm.runInContext("globalThis.instance = wasm.instantiate(new DataView(new Uint8Array([99,0,97,115,109,88]).buffer, 1, 4));", context);
    assert.equal(calls.length, 1);
    assert.deepEqual([...new Uint8Array(calls[0][1])], [0,97,115,109]);
    assert.throws(
        () => vm.runInContext("instance.write(0, new DataView(new SharedArrayBuffer(4)))", context),
        (err) => err?.name === "TypeError" && /SharedArrayBuffer/.test(err.message)
    );
    assert.equal(calls.length, 1);
    const noSabCalls = [];
    const noSabContext = { __wasm: (...args) => { noSabCalls.push(args); return {value:{id:"s2", exports:{}}}; } };
    vm.createContext(noSabContext);
    vm.runInContext("delete globalThis.SharedArrayBuffer;", noSabContext);
    vm.runInContext(source, noSabContext);
    vm.runInContext("wasm.instantiate(new Uint8Array([0,97,115,109]));", noSabContext);
    assert.equal(noSabCalls.length, 1);
});
