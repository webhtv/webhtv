import * as spider from '%s'

if (!globalThis.__JS_SPIDER__) {
    if (spider.__jsEvalReturn) {
        globalThis.req = http
        globalThis.__JS_SPIDER__ = spider.__jsEvalReturn()
    } else if (spider.default) {
        globalThis.__JS_SPIDER__ = typeof spider.default === 'function' ? spider.default() : spider.default
    }
}

const api = globalThis.__JS_SPIDER__
if (api) {
    const subscriptions = new Map()
    const destroy = api.destroy
    let closed = false
    let generation = 0
    let destruction
    const urlForDanmaku = id => {
        if (id == null || String(id).trim() === "") throw new TypeError("Danmaku ID is required")
        return globalThis.getDanmakuUrl(id)
    }
    if (typeof api.getDanmakuUrl !== "function") api.getDanmakuUrl = urlForDanmaku
    if (typeof api.danmakuUrl !== "function") api.danmakuUrl = urlForDanmaku
    const closeSubscription = async entry => {
        entry.active = false
        if (subscriptions.get(entry.token) === entry) subscriptions.delete(entry.token)
        const stop = entry.stop
        entry.stop = undefined
        if (stop) await stop()
    }
    api.startDanmaku = async (id, token) => {
        if (closed) throw new Error("Spider is closed")
        if (subscriptions.has(token)) throw new Error("Danmaku subscription already exists")
        if (typeof api.danmaku !== "function") throw new Error("Spider does not support live danmaku")
        const entry = { token, generation, active: true, stop: undefined }
        subscriptions.set(token, entry)
        try {
            const stop = await api.danmaku(id, item => {
                if (closed || !entry.active || entry.generation !== generation || subscriptions.get(token) !== entry) return
                if (!item || typeof item !== "object" || Array.isArray(item)) throw new TypeError("Danmaku must be an object")
                const json = JSON.stringify(item)
                if (typeof json !== "string") throw new TypeError("Danmaku must be JSON serializable")
                globalThis.__emitDanmaku(token, json)
            })
            if (typeof stop !== "function") throw new TypeError("danmaku must return a stop function")
            entry.stop = stop
            if (closed || !entry.active || entry.generation !== generation || subscriptions.get(token) !== entry) await closeSubscription(entry)
        } catch (error) {
            await closeSubscription(entry)
            throw error
        }
    }
    api.stopDanmaku = async token => {
        const entry = subscriptions.get(token)
        if (entry) await closeSubscription(entry)
    }
    api.destroy = () => {
        if (destruction) return destruction
        closed = true
        generation++
        const entries = [...subscriptions.values()]
        for (const entry of entries) entry.active = false
        destruction = (async () => {
            const failures = []
            for (const entry of entries) {
                try {
                    await closeSubscription(entry)
                } catch (error) {
                    failures.push(error)
                }
            }
            try {
                if (typeof destroy === "function") await destroy.call(api)
            } catch (error) {
                failures.push(error)
            }
            if (failures.length) throw failures[0]
        })()
        return destruction
    }
}
