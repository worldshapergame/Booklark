# Making Booklark mods

A mod adds to Booklark something it doesn't have of its own. API level 1 lets a mod add **voices** for reading aloud;
later levels will add more kinds of things (text rules, book sources, themes) as those parts of the app land.

Mods are small Lua 5.2 programs. Booklark runs them in its own sandboxed interpreter
([LuaJ](https://github.com/luaj/luaj)); they can only use what this page describes. People add a mod from the library's
⋮ menu > **Mods** > **Add a mod**, or by opening a `.blmod` file with Booklark. Before it is added they see its name,
version, author, description and every internet host it may reach.

## The package

A `.blmod` file is a zip (`.bwmod` files, from when the app was called Bookworm, are the same thing and still open):

```
mod.json        what the mod is (below)
main.lua        run when the mod loads
*.lua           other modules, loaded with require("name") or require("dir.name")
anything else   read with files.read("path")
```

Everything may also sit in one top folder inside the zip. Limits: 500 files, 20 MB unpacked.

### mod.json

```json
{
  "id": "tones",
  "name": "Tones",
  "version": "1.0",
  "author": "Someone",
  "description": "Says everything as a beep.",
  "api": 1,
  "hosts": ["api.example.com", "*.cdn.example.com"],
  "settings": [
    {"key": "voice_set", "label": "Voices", "type": "choice", "options": ["all", "short"], "default": "all"},
    {"key": "region", "label": "Region", "type": "text", "default": "eu", "pattern": "[a-z]{2}", "help": "Two letters"},
    {"key": "volume", "label": "Volume", "type": "number", "default": 1, "min": 0, "max": 2},
    {"key": "fast", "label": "Shorter pauses", "type": "switch", "default": false}
  ]
}
```

- `id`: lowercase letters, digits, `_`, `.` and `-`, up to 48 long. It is the mod's identity: a file with the same id
  updates the mod (its settings and storage stay). It also names the mod's voices: a voice `v1` of the mod `tones` is
  remembered as `tones:v1`. These ids are taken: `system`, `booklark`, `bookworm`, `app`, `phone`, `supertonic`, `piper`, `builtin`.
- `api`: the API level the mod was written for. A mod asking for a level newer than the app's isn't added.
- `hosts`: the only internet hosts the mod may reach. `*.example.com` covers any host under `example.com` (the part
  after `*.` needs at least one dot). Leave it out for a mod that doesn't use the internet.
- `settings`: shown on the mod's page for the person to change. Types `text` (optional `pattern`, a regular expression
  the whole value must match), `number` (optional `min`, `max`), `switch` and `choice` (`options`).

## Voices

`main.lua` adds the voices, once, while it loads:

```lua
voices.add{
  list = function()
    return {
      {id = "beep", name = "Beep", language = "en-US", female = false},
      {id = "boop", name = "Boop", language = "it", quality = 10, multilingual = true},
    }
  end,

  speak = function(req)
    -- req.text   the text, in UTF-8
    -- req.voice  one of the ids from list()
    -- req.speed  how much faster than normal (0.5 to 3)
    -- req.pitch  how much higher than normal
    local audio = files.read("beep.mp3")
    return {
      audio = audio,          -- the sound: any format the phone plays (mp3 by default), or "pcm16"
      format = "mp3",         -- "pcm16" is 16-bit little-endian mono and needs rate
      rate = nil,             -- samples per second, for pcm16
      words = {               -- optional: where each word is said, to highlight it as it's read
        {first = 1, last = 5, ms = 0},      -- the word's first and last byte in req.text (1-based, as Lua counts)
        {first = 7, last = 11, ms = 420},   -- and when it starts, in milliseconds from the start of this audio
      },
      speed = 1,              -- the speed the audio already has (1 if left out); Booklark speeds it up the rest of the way
    }
  end,
}
```

- `list()` gives the voices: each needs `id` and `language` (a BCP-47 tag such as `en`, `en-GB`, `zh-Hant-TW`).
  `quality` (higher is better) and `female` help choose among several voices of a language; `multilingual` voices
  can be picked for other languages too.
- `speak(req)` may return the sound in pieces: `{parts = {part1, part2, ...}, speed = ...}`, each part shaped like the
  table above, with its words timed from the start of that part. Pieces at different rates are joined at the first
  one's rate.
- If speaking fails, call `voices.fail(message, down)`. `down = true` says the voice won't work for a while (the service
  is unreachable, a key was refused): Booklark then uses the next voice for a while instead of asking again for every
  sentence. Any other error counts as `down = true` too, and is written to the mod's log.
- Mod voices that use the internet come first when the reader's "online voices first" switch is on; the phone's own
  voices are used when there is no connection.

Time limits: loading has 5 seconds, `list()` 45 seconds, and `speak()` 60 seconds plus 20 ms for each letter of the
text. A mod still running past its limit is stopped, even inside `pcall`.

## What a mod can use

Lua's `string`, `table`, `math` and `bit32` libraries, `pairs`, `ipairs`, `select`, `type`, `tostring`, `tonumber`,
`pcall`, `error`, `assert`, `setmetatable` and the other basic functions. Not available: `io`, `os`, `debug`,
`package`, `load`, `loadstring`, `dofile`, `loadfile`, `collectgarbage`. `string` is shared by all mods and can't be
changed; `string.rep` makes at most 32 MB.

| | |
|---|---|
| `log(...)`, `print(...)` | a line in the mod's log, which its page shows |
| `require(name)` | another of the mod's Lua files: `require("edge.token")` runs `edge/token.lua` once and gives what it returns |
| `files.read(path)` | a file of the mod as a string, or `nil` |
| `settings.get(key)` | a setting's value: the person's, or the default from mod.json |
| `storage.get(key)`, `storage.set(key, value)` | strings the mod keeps between runs (keys up to 100 bytes, 10 MB in all); `set(key, nil)` forgets |
| `http.request{url, method, headers, body, timeout}` | `{status, headers, body, url}`, or `nil, message`. Header names are lowercase. Redirects are followed only to the mod's hosts. `timeout` is in seconds (default 30). Answers up to 32 MB. |
| `http.escape(s)` | `s` encoded for a URL |
| `websocket.open{url, headers, timeout}` | a socket, or `nil, message, {status, headers}` when the server refused (the status and headers it answered with) |
| `ws:send(text)`, `ws:send_binary(bytes)` | `true` if sent |
| `ws:receive(timeout)` | `"text", s` or `"binary", s` or `"closed", code, reason`, or `nil, "timeout"` |
| `ws:close(code, reason)` | closes it; sockets also close when the call that opened them ends |
| `crypto.sha256(s)`, `sha1`, `md5` | the digest, as raw bytes |
| `crypto.hmac_sha256(key, s)`, `hmac_sha1` | the HMAC, as raw bytes |
| `crypto.random(n)` | `n` secure random bytes (up to 4096) |
| `crypto.uuid()` | a random UUID |
| `hex.encode(s)`, `hex.decode(s)` | lowercase hex |
| `base64.encode(s, urlsafe)`, `base64.decode(s)` | `urlsafe = true` gives the URL alphabet without padding |
| `json.encode(v)`, `json.decode(s)` | `json.null` stands for JSON's null; `json.array{}` makes an empty table encode as `[]` |
| `time.now()` | seconds since 1970, with fractions |
| `time.utc(t)` | `t` (default now) in UTC, as `{year, month, day, hour, min, sec, wday, yday}` (`wday` 1 is Sunday) |
| `time.parse_http(s)` | an HTTP date as seconds since 1970, or `nil` |
| `time.sleep(seconds)` | waits |

Only `https://` and `wss://` addresses can be reached, and only on the mod's hosts.

## Trying a mod

Zip the folder (`cd mymod && zip -r ../mymod.blmod .`), send the file to the phone, and open it with Booklark. The
mod's page shows its log; turning the mod off and on again reloads it.

The `:mods` module's tests (`mods/src/test`) build small mods in code and are a good place to see each part of the API
at work.
