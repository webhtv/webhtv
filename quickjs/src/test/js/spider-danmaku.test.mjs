import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";
import test from "node:test";

const source = fs.readFileSync(new URL("../../main/assets/js/lib/spider.js", import.meta.url), "utf8");
const code = source.replace(/^import \* as spider from '%s'\r?\n/, "const spider = { default: () => globalThis.__TEST_API__ };");
assert.notEqual(code, source);

function load(api) {
    const delivered = [];
    const context = {
        __TEST_API__: api,
        getDanmakuUrl: id => "spider://site/" + encodeURIComponent(id),
        __emitDanmaku: (token, json) => delivered.push({ token, item: JSON.parse(json) }),
    };
    context.globalThis = context;
    vm.runInNewContext(code, context);
    return { api: context.__JS_SPIDER__, delivered };
}

test("delayed subscription returning after destroy closes once and drops callbacks", async () => {
    let resolveStart;
    let callback;
    let stopped = 0;
    let destroyed = 0;
    const { api, delivered } = load({
        danmaku: (id, emit) => {
            callback = emit;
            return new Promise(resolve => { resolveStart = resolve; });
        },
        destroy: () => { destroyed++; },
    });
    const start = api.startDanmaku("room", "pending");
    await api.destroy();
    callback({ text: "after-destroy" });
    callback(null);
    resolveStart(() => { stopped++; });
    await start;
    await api.stopDanmaku("pending");
    await api.destroy();
    assert.equal(stopped, 1);
    assert.equal(destroyed, 1);
    assert.deepEqual(delivered, []);
    await assert.rejects(api.startDanmaku("room", "new"), /closed/);
});

test("stop invalidates a pending start and its late handle closes once", async () => {
    let resolveStart;
    let callback;
    let stopped = 0;
    const { api, delivered } = load({
        danmaku: (id, emit) => {
            callback = emit;
            return new Promise(resolve => { resolveStart = resolve; });
        },
    });
    const start = api.startDanmaku("room", "pending");
    await api.stopDanmaku("pending");
    callback({ text: "late" });
    resolveStart(() => { stopped++; });
    await start;
    await api.stopDanmaku("pending");
    await api.destroy();
    assert.equal(stopped, 1);
    assert.deepEqual(delivered, []);
});

test("rejected start detaches callbacks and releases its token for reuse", async () => {
    let callback;
    let starts = 0;
    let stopped = 0;
    const { api, delivered } = load({
        danmaku: async (id, emit) => {
            callback = emit;
            if (++starts === 1) throw new Error("rejected");
            emit({ state: "ready" });
            return () => { stopped++; };
        },
    });
    await assert.rejects(api.startDanmaku("room", "token"), /rejected/);
    callback({ text: "late-from-rejection" });
    assert.deepEqual(delivered, []);
    await api.startDanmaku("room", "token");
    assert.equal(delivered.length, 1);
    assert.equal(delivered[0].item.state, "ready");
    await api.destroy();
    assert.equal(stopped, 1);
});

test("rich content and state pass through while close is idempotent", async () => {
    let callback;
    let stopped = 0;
    const { api, delivered } = load({
        danmaku: async (id, emit) => {
            assert.equal(id, "room/one");
            callback = emit;
            emit({ text: "probe", type: 2, size: 42.5, color: 0x123456, colors: [1, 0xffffff] });
            emit({ state: "ready", msg: "ok" });
            return () => { stopped++; };
        },
    });
    await api.startDanmaku("room/one", "17");
    assert.deepEqual(delivered, [
        { token: "17", item: { text: "probe", type: 2, size: 42.5, color: 0x123456, colors: [1, 0xffffff] } },
        { token: "17", item: { state: "ready", msg: "ok" } },
    ]);
    await api.stopDanmaku("17");
    await api.stopDanmaku("17");
    callback({ text: "late" });
    await api.destroy();
    assert.equal(stopped, 1);
    assert.equal(delivered.length, 2);
});

test("invalid callback and invalid stop reject without keeping subscriptions", async () => {
    let callback;
    const { api, delivered } = load({
        danmaku: async (id, emit) => {
            callback = emit;
            return undefined;
        },
    });
    await assert.rejects(api.startDanmaku("room", "bad"), /stop function/);
    callback({ text: "late" });
    await api.destroy();
    assert.deepEqual(delivered, []);
    const invalid = load({ danmaku: async (id, emit) => { emit([]); return () => {}; } });
    await assert.rejects(invalid.api.startDanmaku("room", "bad"), /must be an object/);
    assert.deepEqual(invalid.delivered, []);
    await invalid.api.destroy();
});

test("both URL aliases work and existing helpers are preserved", async () => {
    const { api } = load({});
    assert.equal(api.getDanmakuUrl("a b"), "spider://site/a%20b");
    assert.equal(api.danmakuUrl("a b"), "spider://site/a%20b");
    assert.throws(() => api.danmakuUrl(), /Danmaku ID is required/);
    assert.throws(() => api.danmakuUrl(null), /Danmaku ID is required/);
    assert.throws(() => api.getDanmakuUrl(undefined), /Danmaku ID is required/);
    assert.throws(() => api.getDanmakuUrl(null), /required|Danmaku/);
    assert.throws(() => api.danmakuUrl(undefined), /required|Danmaku/);
    await api.destroy();
    const custom = load({ getDanmakuUrl: id => "old-get:" + id, danmakuUrl: id => "old-new:" + id });
    assert.equal(custom.api.getDanmakuUrl("room"), "old-get:room");
    assert.equal(custom.api.danmakuUrl("room"), "old-new:room");
    await custom.api.destroy();
});
