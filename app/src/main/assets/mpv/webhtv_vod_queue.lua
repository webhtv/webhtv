local utils = require "mp.utils"
local property = "user-data/webhtv-vod-queue"
local prefetch = "options/prefetch-playlist"
local hex = "[0-9a-f]"
local uuid_v4 = hex:rep(8) .. "%-" .. hex:rep(4) .. "%-4" .. hex:rep(3)
    .. "%-[89ab]" .. hex:rep(3) .. "%-" .. hex:rep(12)
local max_epoch = "9223372036854775807"
local latest, scope, started_id, loaded_id

if not mp.set_property(property, "") then return end
local visible = ""

local function newer(a, b)
    return #a > #b or (#a == #b and a > b)
end

local function valid_epoch(epoch)
    return type(epoch) == "string" and #epoch <= #max_epoch
        and epoch:match("^[1-9][0-9]*$") and not newer(epoch, max_epoch)
end

local function valid_uri(uri)
    if type(uri) ~= "string" or #uri > 100 then return false end
    local port, file = uri:match("^http://127%.0%.0%.1:([1-9][0-9]*)/mpv%-vod%-queue/"
        .. uuid_v4 .. "/([a-z0-9.]+)$")
    return port and #port <= 5 and tonumber(port) <= 65535
        and (file == "index.m3u8" or file == "index.mp4" or file == "index.media")
end

local function native_id(id)
    if type(id) == "number" and id > 0 and id <= 9007199254740991 and id % 1 == 0 then
        return id
    end
end

local function playlist()
    return mp.get_property_native("playlist", {})
end

local function is_current(entry, id)
    return entry and entry.id == id and entry.current == true and entry.playing == true
end

local function is_pair(entries, q)
    return #entries == 2 and entries[1].id == q.base and entries[2].id == q.next
end

local function cleanup(q, entries)
    if q.next ~= 0 then
        entries = entries or playlist()
        if is_pair(entries, q) and ((entries[1].current and not entries[2].playing)
            or (entries[2].current and not entries[1].playing)) then
            -- Native clear preserves current even if this pair advances after the read.
            mp.command_native({"playlist-clear"})
        end
    end
    if q.restore_prefetch then
        mp.set_property_native(prefetch, false)
        q.restore_prefetch = false
    end
end

local function publish()
    local packet = scope and scope.packets[1]
    local text = packet and packet.text or ""
    if text == visible then return end
    if mp.set_property(property, text) then
        visible = text
    elseif scope then
        cleanup(scope)
        scope = nil
        mp.set_property(property, "")
        visible = ""
    end
end

local function relay(q, event, reason)
    if #q.packets >= 8 then
        cleanup(q)
        q.phase, q.packets = nil, {}
        event, reason = "DISCARDED", "RELAY_OVERFLOW"
    end
    q.seq = q.seq + 1
    local seq = tostring(q.seq)
    q.packets[#q.packets + 1] = {seq = seq, text = string.format("%s|%s|%s|%.0f|%.0f|%s",
        q.epoch, seq, event, q.base, q.next, reason or "")}
    publish()
end

local function finish(q, event, reason)
    cleanup(q)
    q.phase = nil
    relay(q, event, reason)
end

local decoder_options = {
    hwdec = true, ["hwdec-software-fallback"] = true, ["vd-lavc-fast"] = true,
    ["vd-lavc-threads"] = true, ["vd-lavc-skiploopfilter"] = true,
}

local function parse_options(payload)
    if payload == nil or payload == "" then return true end
    if type(payload) ~= "string" or #payload > 2048 or not payload:match("^%s*{.*}%s*$") then return false end
    -- Reject null/scalar tokens even if the JSON decoder drops null-valued keys.
    local quoted, escaped = false, false
    for i = 1, #payload do
        local c = payload:sub(i, i)
        if quoted then
            if escaped then escaped = false
            elseif c == "\\" then escaped = true
            elseif c == '"' then quoted = false end
        elseif c == '"' then quoted = true
        elseif not c:match("[%s{},:]") then return false end
    end
    local ok, options = pcall(utils.parse_json, payload)
    if not ok or type(options) ~= "table" then return false end
    for key, value in pairs(options) do
        if not decoder_options[key] or type(value) ~= "string" or #value > 128 then return false end
    end
    return true, next(options) and options or nil
end

local function arm(epoch, uri, options_json)
    if not valid_epoch(epoch) or (latest and not newer(epoch, latest)) then return end
    if scope then cleanup(scope) end
    local q = {epoch = epoch, seq = 0, base = 0, next = 0, packets = {}}
    latest, scope = epoch, q
    if not valid_uri(uri) then return finish(q, "FAILED", "INVALID_URI") end
    local valid, options = parse_options(options_json)
    if not valid then return finish(q, "FAILED", "INVALID_OPTIONS") end

    local entries = playlist()
    if not loaded_id or #entries ~= 1 or not is_current(entries[1], loaded_id)
        or mp.get_property_native("eof-reached", true) then
        return finish(q, "FAILED", "BASE_UNAVAILABLE")
    end
    q.base = loaded_id
    local previous = mp.get_property_native(prefetch)
    if type(previous) ~= "boolean" or (not previous and not mp.set_property_native(prefetch, true)) then
        return finish(q, "FAILED", "PREFETCH_UNAVAILABLE")
    end
    q.restore_prefetch = not previous

    local command = options and {"loadfile", uri, "append", -1, options} or {"loadfile", uri, "append"}
    local result = mp.command_native(command)
    local id = type(result) == "table" and native_id(result.playlist_entry_id)
    entries = playlist()
    if not id or id == q.base then
        -- Use no inferred ID for the relay; a matching private URL permits cleanup only.
        if #entries == 2 and is_current(entries[1], q.base) and entries[2].filename == uri then
            mp.command_native({"playlist-clear"})
        end
        return finish(q, "FAILED", "APPEND_UNCONFIRMED")
    end
    q.next = id
    if not is_pair(entries, q) or not is_current(entries[1], q.base) then
        return finish(q, "FAILED", "BASE_CHANGED")
    end
    q.phase = "armed"
    relay(q, "ARMED")
end

local function ack(epoch, seq)
    local q = scope
    local packet = q and q.packets[1]
    if not packet or epoch ~= q.epoch or seq ~= packet.seq then return end
    table.remove(q.packets, 1)
    publish()
end

local function cancel(epoch)
    if not valid_epoch(epoch) or (latest and newer(latest, epoch)) then return end
    local q = scope
    latest = epoch
    if not q then return end
    if q.epoch ~= epoch then
        cleanup(q)
        scope = nil
        publish()
    elseif q.phase and (q.phase ~= "loaded" or #q.packets > 0) then
        q.packets = {}
        finish(q, "DISCARDED", "CANCELLED")
    end
end

local function revoke_unpublished_load(q)
    if #q.packets > 1 then
        -- A LOADED still behind an unacknowledged packet must not be replayed after departure.
        q.packets = {}
        finish(q, "DISCARDED", "NEXT_DEPARTED")
    end
end

mp.register_script_message("webhtv-arm", arm)
mp.register_script_message("webhtv-ack", ack)
mp.register_script_message("webhtv-cancel", cancel)

mp.register_event("start-file", function(event)
    started_id, loaded_id = native_id(event.playlist_entry_id), nil
    local q = scope
    if not q then return end
    if q.phase == "loaded" then
        revoke_unpublished_load(q)
    elseif q.phase then
        local entries = playlist()
        if q.phase ~= "base-eof" or started_id ~= q.next
            or not is_pair(entries, q) or not is_current(entries[2], q.next) then
            return finish(q, "DISCARDED", "UNEXPECTED_START")
        end
        q.phase = "started"
        relay(q, "STARTED")
    end
end)

mp.register_event("file-loaded", function()
    loaded_id = started_id
    local q = scope
    if not q or q.phase ~= "started" or loaded_id ~= q.next then return end
    local entries = playlist()
    if not is_pair(entries, q) or not is_current(entries[2], q.next) then
        return finish(q, "DISCARDED", "NEXT_CHANGED")
    end
    cleanup(q, entries)
    q.phase = "loaded"
    relay(q, "LOADED")
end)

mp.register_event("end-file", function(event)
    local id = native_id(event.playlist_entry_id)
    if id == started_id then started_id, loaded_id = nil, nil end
    local q = scope
    if not q or not q.phase then return end
    if q.phase == "loaded" then
        if id == q.next and not q.terminal then
            q.terminal = true
            local reason = event.reason == "eof" and "NEXT_EOF"
                or event.reason == "error" and "NEXT_ERROR" or "NEXT_INTERRUPTED"
            relay(q, "TERMINATED", reason)
        end
    elseif id == q.next then
        if event.reason == "eof" or event.reason == "error" then
            finish(q, "FAILED", event.reason == "eof" and "NEXT_EOF" or "NEXT_ERROR")
        else
            finish(q, "DISCARDED", "NEXT_INTERRUPTED")
        end
    elseif q.phase == "armed" and id == q.base then
        if event.reason == "eof" then
            q.phase = "base-eof"
            relay(q, "EOF", "BASE_EOF")
        elseif event.reason == "error" then
            finish(q, "FAILED", "BASE_ERROR")
        else
            finish(q, "DISCARDED", "BASE_INTERRUPTED")
        end
    end
end)
