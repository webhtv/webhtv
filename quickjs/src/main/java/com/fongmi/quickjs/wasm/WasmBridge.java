package com.fongmi.quickjs.wasm;

import com.github.catvod.wasm.WasmRuntime;
import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSFunction;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.QuickJSContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;

/** Copy-based WASM binding. All QuickJS access stays on the context owner thread. */
public final class WasmBridge implements AutoCloseable {
    private static final int MAX_TRANSFER = 16 * 1024 * 1024;
    private static final int MAX_SESSIONS = 64;
    private final QuickJSContext ctx;
    private final Thread owner = Thread.currentThread();
    private final WasmRuntime runtime = new WasmRuntime();
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final String prefix = UUID.randomUUID().toString() + ":";
    private int sequence;
    private boolean closed;

    public WasmBridge(QuickJSContext ctx, String source) {
        if (source == null || source.isBlank()) throw new IllegalArgumentException("WASM bridge source is missing");
        this.ctx = ctx;
        ctx.getGlobalObject().setProperty("__wasm", this::dispatch);
        try { ctx.evaluate(source, "wasm.js"); }
        catch (RuntimeException | Error error) { close(); throw error; }
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("WASM bridge requires its context thread");
    }

    private Object dispatch(Object... args) {
        checkOwner();
        JSObject response = ctx.createNewJSObject();
        try {
            if (closed) throw new IllegalStateException("WASM bridge is closed");
            Object value = operation(args);
            try { ctx.setProperty(response,"value",value); }
            finally { if (value instanceof JSObject object) object.release(); }
        } catch (Exception error) {
            String type = error instanceof WasmRuntime.CompileException ? "CompileError"
                : error instanceof WasmRuntime.LinkException ? "LinkError"
                : error instanceof WasmRuntime.LimitException || error instanceof IndexOutOfBoundsException ? "RangeError"
                : error instanceof TimeoutException ? "TimeoutError"
                : error instanceof CancellationException || error instanceof InterruptedException ? "AbortError"
                : error instanceof IllegalArgumentException ? "TypeError" : "RuntimeError";
            response.setProperty("error",type);
            response.setProperty("message",error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
        } finally {
            for (Object arg : args) if (arg instanceof JSObject object) object.release();
        }
        return response;
    }

    private Object operation(Object[] args) throws Exception {
        String operation = (String) args[0];
        if (operation.equals("instantiate")) return instantiate(binary(args[1]),(JSObject) args[2],timeout(args[3]));
        Session session = sessions.get(String.valueOf(args[1]));
        if (session == null) throw new IllegalStateException("WASM instance is closed or belongs to another context");
        return switch (operation) {
            case "call" -> call(session,(String) args[2],(JSArray) args[3],timeout(args[4]));
            case "read" -> {
                int length = index(args[3]);
                if (length > MAX_TRANSFER) throw new IllegalArgumentException("WASM byte budget exhausted");
                yield session.instance.memory().read(index(args[2]),length);
            }
            case "write" -> { session.instance.memory().write(index(args[2]),binary(args[3])); yield null; }
            case "grow" -> session.instance.memory().grow(index(args[2]));
            case "size" -> session.instance.memory().pages() * 65536;
            case "close" -> { sessions.remove(String.valueOf(args[1])); session.close(); yield null; }
            default -> throw new IllegalArgumentException("Unsupported WASM operation: " + operation);
        };
    }

    private static int index(Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("Invalid WASM index");
        double raw = number.doubleValue();
        if (!Double.isFinite(raw) || raw < 0 || raw > Integer.MAX_VALUE || raw != Math.floor(raw)) throw new IllegalArgumentException("Invalid WASM index");
        return (int) raw;
    }

    private static long timeout(Object value) {
        int timeout = index(value);
        if (timeout < 1 || timeout > 30000) throw new IllegalArgumentException("WASM timeout must be 1..30000 ms");
        return timeout;
    }

    private static byte[] binary(Object value) {
        if (!(value instanceof byte[] bytes)) throw new IllegalArgumentException("WASM requires an ArrayBuffer");
        if (bytes.length > MAX_TRANSFER) throw new IllegalArgumentException("WASM byte budget exhausted");
        return bytes;
    }

    private Object instantiate(byte[] bytes, JSObject imports, long timeout) throws Exception {
        if (sessions.size() >= MAX_SESSIONS) throw new IllegalArgumentException("WASM session budget exhausted");
        WasmRuntime.Module module = runtime.compileTimed(timeout,bytes);
        List<JSFunction> callbacks = new ArrayList<>();
        WasmRuntime.Instance instance = null;
        try {
            Map<String, Map<String,Object>> links = new LinkedHashMap<>();
            for (WasmRuntime.Import spec : module.imports()) {
                if (spec.kind() != WasmRuntime.Kind.FUNCTION) throw new IllegalArgumentException("Unsupported WASM import kind: " + spec.kind());
                requireNumeric(spec.signature());
                Object value = imports.getProperty(spec.module());
                if (!(value instanceof JSObject namespace)) throw new IllegalArgumentException("Missing WASM import module: " + spec.module());
                JSFunction callback;
                try { callback = namespace.getJSFunction(spec.name()); } finally { namespace.release(); }
                if (callback == null) throw new IllegalArgumentException("Missing WASM import function: " + spec.module() + "." + spec.name());
                callbacks.add(callback);
                WasmRuntime.Function function = runtime.function(spec.signature(),(owner,arguments) -> host(callback,spec.signature(),arguments));
                links.computeIfAbsent(spec.module(), key -> new LinkedHashMap<>()).put(spec.name(),function);
            }
            for (WasmRuntime.Export spec : module.exports()) {
                if (spec.kind() == WasmRuntime.Kind.FUNCTION) requireNumeric(spec.signature());
                else if (spec.kind() != WasmRuntime.Kind.MEMORY) throw new IllegalArgumentException("Unsupported WASM export kind: " + spec.kind());
            }
            instance = runtime.instantiateTimed(timeout,module,links);
            String id = prefix + ++sequence;
            JSObject result = ctx.createNewJSObject();
            JSObject exports = ctx.createNewJSObject();
            try {
                for (WasmRuntime.Export spec : module.exports()) {
                    if (spec.kind() != WasmRuntime.Kind.FUNCTION) continue;
                    JSObject signature = ctx.createNewJSObject();
                    JSArray params = types(spec.signature().params());
                    JSArray results = types(spec.signature().results());
                    try {
                        signature.setProperty("params",params);
                        signature.setProperty("results",results);
                    } finally { params.release(); results.release(); }
                    exports.setProperty(spec.name(),signature);
                    signature.release();
                }
                result.setProperty("id",id);
                result.setProperty("exports",exports);
                sessions.put(id,new Session(module,instance,callbacks));
                return result;
            } finally { exports.release(); }
        } catch (Exception | Error failure) {
            if (instance != null) instance.close();
            module.close();
            for (JSFunction callback : callbacks) callback.release();
            throw failure;
        }
    }

    private JSArray types(List<WasmRuntime.Type> types) {
        JSArray array = ctx.createNewJSArray();
        for (int i=0;i<types.size();i++) array.set(types.get(i).name().toLowerCase(java.util.Locale.ROOT),i);
        return array;
    }

    private static void requireNumeric(WasmRuntime.Signature signature) {
        for (WasmRuntime.Type type : signature.params()) requireNumeric(type);
        for (WasmRuntime.Type type : signature.results()) requireNumeric(type);
    }
    private static void requireNumeric(WasmRuntime.Type type) {
        if (type != WasmRuntime.Type.I32 && type != WasmRuntime.Type.I64 && type != WasmRuntime.Type.F32 && type != WasmRuntime.Type.F64)
            throw new IllegalArgumentException("Unsupported WASM JS value type: " + type);
    }

    private static Object number(WasmRuntime.Type type, Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("WASM numeric value required");
        return switch(type) {
            case I32 -> number.intValue();
            case I64 -> { if (!(value instanceof Long)) throw new IllegalArgumentException("WASM i64 requires BigInt"); yield number.longValue(); }
            case F32 -> number.floatValue();
            case F64 -> number.doubleValue();
            default -> throw new IllegalArgumentException("Unsupported WASM JS value type: " + type);
        };
    }

    private Object[] host(JSFunction callback, WasmRuntime.Signature signature, Object[] args) {
        checkOwner();
        Object[] converted = args.clone();
        for (int i=0;i<converted.length;i++) if (converted[i] instanceof Float number) converted[i] = number.doubleValue();
        Object raw = callback.call(converted);
        if (!(raw instanceof JSObject result)) throw new IllegalArgumentException("Invalid WASM host result");
        try {
            Object error = result.getProperty("error");
            if (error != null) throw new IllegalStateException(String.valueOf(error));
            Object value = result.getProperty("value");
            try {
                List<WasmRuntime.Type> types = signature.results();
                if (types.isEmpty()) return new Object[0];
                if (types.size() == 1) return new Object[]{number(types.get(0),value)};
                if (!(value instanceof JSArray array)) throw new IllegalArgumentException("WASM host must return result array");
                return arguments(types,array);
            } finally { if (value instanceof JSObject object) object.release(); }
        } finally { result.release(); }
    }

    private Object call(Session session, String name, JSArray args, long timeout) throws Exception {
        List<WasmRuntime.Type> params = session.module.signature(name).params();
        Object[] values = session.instance.callTimed(timeout,name,arguments(params,args));
        JSArray result = ctx.createNewJSArray();
        for (int i=0;i<values.length;i++) result.set(values[i] instanceof Float number ? number.doubleValue() : values[i],i);
        return result;
    }
    private static Object[] arguments(List<WasmRuntime.Type> types, JSArray array) {
        if (array.length() != types.size()) throw new IllegalArgumentException("Invalid WASM argument count");
        Object[] values = new Object[types.size()];
        for (int i=0;i<values.length;i++) {
            Object value = array.get(i);
            try { values[i] = number(types.get(i),value); }
            finally { if (value instanceof JSObject object) object.release(); }
        }
        return values;
    }

    public void cancel() { runtime.cancel(); }

    @Override public void close() {
        checkOwner();
        if (closed) return;
        closed = true;
        runtime.close();
        for (Session session : sessions.values()) session.close();
        sessions.clear();
    }

    private static final class Session implements AutoCloseable {
        final WasmRuntime.Module module;
        final WasmRuntime.Instance instance;
        final List<JSFunction> callbacks;
        Session(WasmRuntime.Module module, WasmRuntime.Instance instance, List<JSFunction> callbacks) {
            this.module=module; this.instance=instance; this.callbacks=callbacks;
        }
        @Override public void close() {
            instance.close(); module.close();
            for (JSFunction callback : callbacks) callback.release();
            callbacks.clear();
        }
    }
}
