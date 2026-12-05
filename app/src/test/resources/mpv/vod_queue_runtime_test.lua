local host = mp
local source = (arg and arg[1]) or "app/src/main/assets/mpv/webhtv_vod_queue.lua"
local property = "user-data/webhtv-vod-queue"
local prefetch = "options/prefetch-playlist"
local root = "http://127.0.0.1:4321/mpv-vod-queue/01234567-89ab-4def-a012-3456789abcde/"
local uri = root .. "index.mp4"

local function equal(actual, expected)
    assert(actual == expected, "expected " .. tostring(expected) .. ", got " .. tostring(actual))
end

local option_fixtures = {
    ['{}'] = {},
    ['{' .. string.rep(' ', 2046) .. '}'] = {},
    ['{"hwdec":"mediacodec-copy","hwdec-software-fallback":"3","vd-lavc-fast":"no","vd-lavc-threads":"0","vd-lavc-skiploopfilter":"default"}'] = {
        hwdec = "mediacodec-copy", ["hwdec-software-fallback"] = "3", ["vd-lavc-fast"] = "no",
        ["vd-lavc-threads"] = "0", ["vd-lavc-skiploopfilter"] = "default",
    },
    ['{"vo":"gpu"}'] = {vo = "gpu"},
    ['{"hwdec":true}'] = {hwdec = true},
    ['{"hwdec":1}'] = {hwdec = 1},
    ['{"hwdec":{}}'] = {hwdec = {}},
    ['{"hwdec":[]}'] = {hwdec = {}},
    ['{"hwdec":null}'] = {},
    ['[]'] = {},
    ['{"hwdec":"' .. string.rep("a", 129) .. '"}'] = {hwdec = string.rep("a", 129)},
    ['{"hwdec":"' .. string.rep("a", 128) .. '"}'] = {hwdec = string.rep("a", 128)},
}
if not host then
    package.preload["mp.utils"] = function()
        return {parse_json = function(text) return option_fixtures[text], "fixture parse error" end}
    end
end

local function runtime(prefetch_value)
    local s = { entries = {81}, current = 81, playing = 81, output = "", writes = 0,
        prefetch = prefetch_value, appended = 0, cleared = 0, next_id = 150, filenames = {} }
    local messages, events = {}, {}
    mp = {
        get_property_native = function(name, default)
            if name == "playlist" then
                local list = {}
                for i, id in ipairs(s.entries) do
                    list[i] = {id = id, current = id == s.current, playing = id == s.playing,
                        filename = s.filenames[id]}
                end
                return list
            elseif name == prefetch then
                return s.prefetch
            elseif name == "eof-reached" then
                return s.eof_reached or false
            end
            return default
        end,
        set_property = function(name, value)
            equal(name, property)
            s.output = value
            s.writes = s.writes + 1
            return true
        end,
        set_property_native = function(name, value)
            equal(name, prefetch)
            s.prefetch = value
            return true
        end,
        command_native = function(command)
            if command[1] == "loadfile" then
                equal(command[3], "append")
                if command[5] then
                    equal(#command, 5)
                    equal(command[4], -1)
                    s.successor_options = command[5]
                else
                    equal(#command, 3)
                end
                s.appended = s.appended + 1
                local id = s.next_id
                s.next_id = s.next_id + 1
                s.entries[#s.entries + 1] = id
                s.filenames[id] = command[2]
                if s.after_append then s.after_append() end
                if not s.no_id then return {playlist_entry_id = id} end
                return true
            end
            equal(command[1], "playlist-clear")
            s.cleared = s.cleared + 1
            s.entries = s.current and {s.current} or {}
            return true
        end,
        register_script_message = function(name, fn) messages[name] = fn end,
        register_event = function(name, fn) events[name] = fn end,
    }
    local load, err = loadfile(source)
    assert(load, "queue relay unavailable: " .. tostring(err))
    load()

    s.arm = assert(messages["webhtv-arm"])
    s.ack = assert(messages["webhtv-ack"])
    s.cancel = assert(messages["webhtv-cancel"])
    s.start = function(id) events["start-file"]({playlist_entry_id = id}) end
    s.loaded = function() events["file-loaded"]({}) end
    s.done = function(id, reason)
        events["end-file"]({playlist_entry_id = id, reason = reason, file_error = "not for wire: " .. uri})
    end
    s.expect = function(epoch, seq, event, base, next_id, reason)
        local prefix = table.concat({epoch, seq, event, base, next_id}, "|") .. "|"
        equal(s.output:sub(1, #prefix), prefix)
        local actual = s.output:sub(#prefix + 1)
        if reason then equal(actual, reason) end
        assert(actual == "" or actual:match("^[A-Z][A-Z_]*$"), "non-enum reason")
    end
    s.load_next = function()
        s.current, s.playing = 150, 150
        s.start(150)
    end
    s.start(81)
    s.loaded()
    return s
end

local function verify()
    for _, payload in ipairs({"", "{}", "{" .. string.rep(" ", 2046) .. "}"}) do
        local legacy = runtime(false)
        legacy.arm("1", uri, payload)
        legacy.expect("1", 1, "ARMED", 81, 150)
        equal(legacy.successor_options, nil)
    end
    local valid = '{"hwdec":"mediacodec-copy","hwdec-software-fallback":"3","vd-lavc-fast":"no","vd-lavc-threads":"0","vd-lavc-skiploopfilter":"default"}'
    local configured = runtime(false)
    configured.arm("1", uri, valid)
    configured.expect("1", 1, "ARMED", 81, 150)
    for key, value in pairs(option_fixtures[valid]) do equal(configured.successor_options[key], value) end
    equal(configured.current, 81)
    equal(configured.playing, 81)
    equal(configured.appended, 1)
    configured.done(81, "eof")
    configured.load_next()
    configured.loaded()
    for seq, event in ipairs({"ARMED", "EOF", "STARTED", "LOADED"}) do
        configured.expect("1", seq, event, 81, 150)
        configured.ack("1", tostring(seq))
    end
    equal(configured.output, "")
    local boundary = runtime(false)
    boundary.arm("1", uri, '{"hwdec":"' .. string.rep("a", 128) .. '"}')
    equal(boundary.successor_options.hwdec, string.rep("a", 128))
    for _, payload in ipairs({
        "{", "not-json", "[]", "null", "true", '"hwdec"',
        '{"vo":"gpu"}', '{"hwdec":true}', '{"hwdec":1}', '{"hwdec":{}}',
        '{"hwdec":[]}', '{"hwdec":null}', '{"hwdec":"' .. string.rep("a", 129) .. '"}',
        "{" .. string.rep(" ", 2047) .. "}", true, 7,
    }) do
        local invalid = runtime(false)
        invalid.arm("1", uri, payload)
        invalid.expect("1", 1, "FAILED", 0, 0, "INVALID_OPTIONS")
        equal(invalid.appended, 0)
        equal(invalid.prefetch, false)
        equal(invalid.current, 81)
        equal(invalid.playing, 81)
    end
    local generic = runtime(false)
    generic.arm("1", root .. "index.media")
    generic.expect("1", 1, "ARMED", 81, 150)
    equal(generic.appended, 1)

    local s = runtime(false)
    local initial_writes = s.writes
    s.arm("1", uri)
    s.expect("1", 1, "ARMED", 81, 150)
    equal(s.prefetch, true)
    equal(table.concat(s.entries, ","), "81,150")
    s.arm("1", uri)
    equal(s.appended, 1)
    s.done(80, "eof")
    s.loaded()
    s.ack("2", "1")
    s.ack("1", "2")
    equal(s.writes, initial_writes + 1)
    s.done(81, "eof")
    s.done(81, "eof")
    s.load_next()
    s.loaded()
    s.loaded()
    s.done(81, "eof")
    s.expect("1", 1, "ARMED", 81, 150)
    equal(s.prefetch, false)
    equal(table.concat(s.entries, ","), "150")
    s.ack("1", "1")
    s.expect("1", 2, "EOF", 81, 150)
    s.ack("1", "2")
    s.expect("1", 3, "STARTED", 81, 150)
    s.ack("1", "3")
    s.expect("1", 4, "LOADED", 81, 150)
    s.ack("1", "4")
    equal(s.output, "")
    s.done(150, "eof")
    s.expect("1", 5, "TERMINATED", 81, 150, "NEXT_EOF")
    s.done(150, "eof")
    s.expect("1", 5, "TERMINATED", 81, 150, "NEXT_EOF")
    s.ack("1", "5")
    equal(s.output, "")

    s = runtime(true)
    s.arm("4", root .. "index.m3u8")
    s.ack("4", "1")
    s.cancel("3")
    equal(#s.entries, 2)
    s.cancel("4")
    s.expect("4", 2, "DISCARDED", 81, 150)
    equal(s.prefetch, true)
    equal(table.concat(s.entries, ","), "81")
    s.start(150)
    s.loaded()
    s.done(81, "eof")
    s.arm("4", uri)
    equal(s.appended, 1)
    s.ack("4", "2")
    equal(s.output, "")

    s = runtime(false)
    s.arm("5", uri)
    s.done(81, "eof")
    s.load_next()
    s.cancel("5")
    s.expect("5", 4, "DISCARDED", 81, 150)
    equal(table.concat(s.entries, ","), "150")
    s.loaded()
    s.ack("5", "4")
    equal(s.output, "")

    s = runtime(false)
    s.arm("6", uri)
    s.done(81, "eof")
    s.entries = {81, 90, 150}
    s.current, s.playing = 90, 90
    s.start(90)
    s.loaded()
    s.expect("6", 1, "ARMED", 81, 150)
    s.ack("6", "1")
    s.expect("6", 2, "EOF", 81, 150)
    s.ack("6", "2")
    s.expect("6", 3, "DISCARDED", 81, 150)
    equal(s.cleared, 0)
    equal(s.prefetch, false)
    s.ack("6", "3")
    equal(s.output, "")

    for _, reason in ipairs({"eof", "error"}) do
        s = runtime(false)
        s.arm("7", uri)
        s.ack("7", "1")
        s.done(81, "eof")
        s.ack("7", "2")
        s.load_next()
        s.ack("7", "3")
        s.done(150, reason)
        s.expect("7", 4, "FAILED", 81, 150)
        s.loaded()
        s.ack("7", "4")
        equal(s.output, "")
        equal(s.prefetch, false)
    end

    s = runtime(false)
    s.arm("8", uri)
    s.done(80, "eof")
    s.load_next()
    s.loaded()
    s.ack("8", "1")
    s.expect("8", 2, "DISCARDED", 81, 150)
    equal(s.prefetch, false)

    s = runtime(false)
    s.after_append = function() s.entries, s.current, s.playing = {81, 90, 150}, 90, 90 end
    s.arm("9", uri)
    s.expect("9", 1, "FAILED", 81, 150)
    equal(s.cleared, 0)
    equal(s.prefetch, false)

    s = runtime(false)
    s.no_id = true
    s.arm("10", uri)
    s.expect("10", 1, "FAILED", 81, 0)
    equal(table.concat(s.entries, ","), "81")
    equal(s.prefetch, false)

    s = runtime(false)
    s.arm("10", uri)
    s.done(81, "eof")
    s.load_next()
    s.loaded()
    s.entries, s.current, s.playing = {90}, 90, 90
    s.start(90)
    s.expect("10", 5, "DISCARDED", 81, 150)
    s.ack("10", "1")
    s.expect("10", 5, "DISCARDED", 81, 150)
    s.ack("10", "5")
    equal(s.output, "")

    s = runtime(false)
    s.entries[2] = 90
    s.arm("10", uri)
    s.expect("10", 1, "FAILED", 0, 0)
    equal(s.appended, 0)
    equal(s.cleared, 0)

    s = runtime(false)
    s.arm("11", uri)
    s.cancel("12")
    s.arm("12", uri)
    equal(s.appended, 1)
    s.arm("13", uri)
    s.expect("13", 1, "ARMED", 81, 151)
    s.ack("11", "1")
    s.expect("13", 1, "ARMED", 81, 151)
    equal(table.concat(s.entries, ","), "81,151")
    s.cancel("13")
    equal(s.prefetch, false)

    for _, invalid in ipairs({
        uri .. "?x=1", uri .. "#x", uri:gsub("127.0.0.1", "localhost"),
        uri:gsub("4321", "65536"), uri:gsub("4321", "0"),
        uri:gsub("/mpv%-vod%-queue/", "/v/"), uri:gsub("abcde", "ABcde"),
        uri:gsub("4def", "5def"), uri:gsub("a012", "7012"),
        uri:gsub("index", "%%69ndex"), uri:gsub("127.0.0.1", "app@127.0.0.1"),
        uri:gsub("http:", "https:"), uri:gsub("index.mp4", "some.mp4"),
        (uri:gsub("127.0.0.1:", "127.0.0.1.example:")),
    }) do
        s = runtime(false)
        s.arm("1", invalid)
        s.expect("1", 1, "FAILED", 0, 0)
        equal(s.appended, 0)
        equal(s.prefetch, false)
    end

    s = runtime(false)
    s.arm("01", uri)
    s.arm("9223372036854775808", uri)
    equal(s.appended, 0)
    s.arm("9223372036854775807", uri)
    s.expect("9223372036854775807", 1, "ARMED", 81, 150)
    s.ack("9223372036854775807", "1")
    equal(s.output, "")
end

local function run()
    local ok, err = xpcall(verify, debug.traceback)
    if host then
        mp = host
        if ok then host.msg.info("vod_queue_runtime_test: PASS") else host.msg.error(err) end
        host.keep_running = false
        host.commandv("quit", ok and "0" or "1")
    else
        assert(ok, err)
        print("vod_queue_runtime_test: PASS")
    end
end

if host then host.add_timeout(0, run) else run() end
