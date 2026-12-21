(() => {
    const host = globalThis.__wasm;
    const maxBytes = 16 * 1024 * 1024;
    function run(...args) {
        const result = host(...args);
        if (!result || typeof result !== "object") throw new Error("Invalid WASM host response");
        if (result.error) {
            const error = new Error(result.message || "WASM operation failed");
            error.name = result.error;
            throw error;
        }
        return result.value;
    }
    function bytes(value) {
        const isShared = buffer => typeof SharedArrayBuffer !== "undefined" && buffer instanceof SharedArrayBuffer;
        if (isShared(value)) throw new TypeError("WASM SharedArrayBuffer is not supported");
        if (ArrayBuffer.isView(value)) {
            if (isShared(value.buffer)) throw new TypeError("WASM SharedArrayBuffer is not supported");
        } else if (!(value instanceof ArrayBuffer)) {
            throw new TypeError("WASM requires an ArrayBuffer or view");
        }
        const length = value.byteLength;
        if (length > maxBytes) throw new RangeError("WASM byte budget exhausted");
        const view = ArrayBuffer.isView(value) ? new Uint8Array(value.buffer,value.byteOffset,length) : new Uint8Array(value);
        return new Uint8Array(view).buffer;
    }
    function range(value) {
        if (!Number.isSafeInteger(value) || value < 0 || value > 0x7fffffff) throw new RangeError("Invalid WASM memory range");
        return value;
    }
    function instantiate(binary, imports = {}, options = {}) {
        const linked = Object.create(null);
        for (const module of Object.keys(imports)) {
            linked[module] = Object.create(null);
            for (const name of Object.keys(imports[module])) {
                const fn = imports[module][name];
                if (typeof fn !== "function") throw new TypeError("Only WASM function imports are supported");
                linked[module][name] = (...args) => {
                    try {
                        const value = fn(...args);
                        if (value && typeof value.then === "function") throw new TypeError("WASM imports must be synchronous");
                        return {value};
                    } catch (error) { return {error:String(error)}; }
                };
            }
        }
        const timeout = options.timeoutMs === undefined ? 1000 : options.timeoutMs;
        if (!Number.isSafeInteger(timeout) || timeout < 1 || timeout > 30000) throw new RangeError("WASM timeout must be 1..30000 ms");
        const info = run("instantiate",bytes(binary),linked,timeout);
        let closed = false;
        function active() { if (closed) throw new Error("WASM instance is closed"); }
        return Object.freeze({
            exports: Object.freeze(info.exports),
            call(name,...args) { active(); const values = run("call",info.id,String(name),args,timeout); return values.length > 1 ? values : values[0]; },
            read(offset,length) { active(); return new Uint8Array(run("read",info.id,range(offset),range(length))); },
            write(offset,value) { active(); run("write",info.id,range(offset),bytes(value)); },
            grow(pages) { active(); const previous = run("grow",info.id,range(pages)); if (previous < 0) throw new RangeError("WASM memory cannot grow"); return previous; },
            get byteLength() { active(); return run("size",info.id); },
            close() { if (!closed) { closed = true; run("close",info.id); } }
        });
    }
    Object.defineProperty(globalThis,"wasm",{value:Object.freeze({instantiate}),configurable:true});
})();
