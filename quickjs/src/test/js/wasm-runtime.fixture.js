(() => {
    function check(value,message) { if (!value) throw new Error(message); }
    function fails(action,text) { try { action(); } catch(error) { check(String(error).includes(text),"Wrong failure: " + error); return; } throw new Error("Missing error: " + text); }
    const add = new Uint8Array([0,97,115,109,1,0,0,0,1,7,1,96,2,127,127,1,127,3,2,1,0,7,7,1,3,97,100,100,0,0,10,9,1,7,0,32,0,32,1,106,11]);
    const imported = new Uint8Array([0,97,115,109,1,0,0,0,1,6,1,96,1,127,1,127,2,17,1,3,101,110,118,9,105,110,99,114,101,109,101,110,116,0,0,3,2,1,0,7,7,1,3,114,117,110,0,1,10,8,1,6,0,32,0,16,0,11]);
    const memory = new Uint8Array([0,97,115,109,1,0,0,0,5,4,1,1,1,2,7,10,1,6,109,101,109,111,114,121,2,0]);
    const spin = new Uint8Array([0,97,115,109,1,0,0,0,1,4,1,96,0,0,3,2,1,0,7,8,1,4,115,112,105,110,0,0,10,9,1,7,0,3,64,12,0,11,11]);
    const padded = new Uint8Array(add.length + 2); padded.set(add,1);
    const instance = wasm.instantiate(padded.subarray(1,1+add.length));
    check(instance.call("add",19,23) === 42,"real WASM arithmetic");
    fails(() => instance.call("add",1),"argument count");
    instance.close(); instance.close();
    fails(() => instance.call("add",19,23),"closed");
    const host = wasm.instantiate(imported,{env:{increment:value => value+1}});
    check(host.call("run",41) === 42,"real host import");
    host.close();
    const rejected = wasm.instantiate(imported,{env:{increment:() => { throw new Error("host-sentinel"); }}});
    fails(() => rejected.call("run",41),"host-sentinel"); rejected.close();
    const mem = wasm.instantiate(memory);
    mem.write(65532,new Uint8Array([7,8,9,10]));
    check([...mem.read(65532,4)].join(",") === "7,8,9,10","linear memory bytes");
    check(mem.grow(1) === 1 && mem.byteLength === 131072,"memory grow");
    fails(() => mem.grow(1),"cannot grow");
    fails(() => mem.read(131071,2),"out of bounds");
    mem.close();
    const fresh = wasm.instantiate(memory); check(fresh.read(0,1)[0] === 0,"stale memory crossed sessions"); fresh.close();
    fails(() => wasm.instantiate(new Uint8Array([0,1,2])),"CompileError");
    fails(() => wasm.instantiate(new Uint8Array([0,97,115,109,1,0,0,0,5,4,1,3,1,2])),"Shared WASM memory");
    if (typeof SharedArrayBuffer === "function") {
        fails(() => wasm.instantiate(new Uint8Array(new SharedArrayBuffer(8))),"SharedArrayBuffer");
        fails(() => wasm.instantiate(new DataView(new SharedArrayBuffer(8))),"SharedArrayBuffer");
    }
    const loop = wasm.instantiate(spin,{}, {timeoutMs:20});
    fails(() => loop.call("spin"),"deadline"); loop.close();
    globalThis.openForCleanup = wasm.instantiate(add);
    globalThis.__WASM_FIXTURE_PASS__ = true;
})();
