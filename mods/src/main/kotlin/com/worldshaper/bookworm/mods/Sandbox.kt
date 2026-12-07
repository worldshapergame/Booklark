package com.worldshaper.bookworm.mods

import org.luaj.vm2.Globals
import org.luaj.vm2.LoadState
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaString
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.compiler.LuaC
import org.luaj.vm2.lib.BaseLib
import org.luaj.vm2.lib.Bit32Lib
import org.luaj.vm2.lib.DebugLib
import org.luaj.vm2.lib.PackageLib
import org.luaj.vm2.lib.StringLib
import org.luaj.vm2.lib.TableLib
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.jse.JseMathLib
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs

/**
 * Stops a mod's code: it ran out of time, or what it was doing is no longer wanted. An [Error], not an exception, so
 * that the mod's own `pcall` can't catch it and carry on.
 */
internal class ModStopped(val cancelled: Boolean, message: String) : Error(message)

/**
 * The time one call into a mod may take, and the ways to stop it early. The mod's Lua code is checked every few
 * thousand instructions; waits for the network or for time to pass never go beyond what is left and end when the
 * call is cancelled. What the call opened (connections) is closed when it ends.
 */
internal class Budget(val limitMs: Long) {
    @Volatile var cancelled = false
        private set
    private var deadline = Long.MAX_VALUE
    private val onCancel = ArrayList<() -> Unit>()
    private val onEnd = ArrayList<() -> Unit>()

    fun start() { deadline = System.nanoTime() + limitMs * 1_000_000 }

    fun remainingMs(): Long = ((deadline - System.nanoTime()) / 1_000_000).coerceAtLeast(0)

    fun check() {
        if (cancelled || Thread.currentThread().isInterrupted) throw ModStopped(true, "stopped")
        if (System.nanoTime() > deadline) throw ModStopped(false, "took longer than ${limitMs / 1000.0} s".replace(".0 s", " s"))
    }

    fun cancel() {
        val run = synchronized(this) { cancelled = true; onCancel.toList() }
        for (f in run) runCatching(f)
    }

    /** [f] is run if the call is cancelled (to abort a request at once). */
    fun onCancel(f: () -> Unit) = synchronized(this) { onCancel += f }

    /** [f] is run when the call ends, however it ends. */
    fun onEnd(f: () -> Unit) = synchronized(this) { onEnd += f }

    fun end() {
        val run = synchronized(this) { onEnd.toList().also { onEnd.clear(); onCancel.clear() } }
        for (f in run.asReversed()) runCatching(f)
    }

    /**
     * Waits for [poll] to give something, up to [ms] and no longer than is left; null when the time ran out first.
     * [poll] is given how long it may wait at most.
     */
    fun <T> wait(ms: Long, poll: (Long) -> T?): T? {
        val until = System.nanoTime() + ms.coerceAtMost(remainingMs()) * 1_000_000
        while (true) {
            check()
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            try {
                poll(left.coerceAtMost(SLICE_MS))?.let { return it }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw ModStopped(true, "stopped")
            }
        }
    }

    companion object {
        const val SLICE_MS = 50L
    }
}

/** A table nothing can be added to or changed in: what is shared between mods. */
internal class ReadOnlyTable(from: LuaTable) : LuaTable() {
    private var sealed = false

    init {
        var k: LuaValue = NIL
        while (true) {
            val n = from.next(k)
            k = n.arg1()
            if (k.isnil()) break
            super.rawset(k, n.arg(2))
        }
        sealed = true
    }

    private fun refuse(): Nothing = throw LuaError("this table can't be changed")
    override fun setmetatable(metatable: LuaValue?): LuaValue = refuse()
    override fun set(key: Int, value: LuaValue?) = refuse()
    override fun set(key: LuaValue?, value: LuaValue?) = refuse()
    override fun rawset(key: Int, value: LuaValue?) { if (sealed) refuse() else super.rawset(key, value) }
    override fun rawset(key: LuaValue?, value: LuaValue?) { if (sealed) refuse() else super.rawset(key, value) }
    override fun insert(pos: Int, value: LuaValue?) = refuse()
    override fun remove(pos: Int): LuaValue = refuse()
    override fun sort(comparator: LuaValue?) = refuse()
}

/**
 * A mod's Lua world: Lua 5.2 with its basic functions, `string`, `table`, `math` and `bit32`, and nothing that reaches
 * outside it. There is no `io`, `os`, `debug`, `luajava`, `package`, `load`, `loadfile` or `dofile`; what a mod can
 * do besides compute is what the app hands it ([ModApi]). Every few thousand instructions [budget] is checked, so a
 * mod that loops forever is stopped.
 */
internal object Sandbox {
    const val HOOK_EVERY = 2000

    /** The most a `string.rep` may make. */
    const val MAX_STRING = 32 * 1024 * 1024

    /**
     * The string library, one for every mod, that none can change. Strings' methods (`s:upper()`) come from it: Lua
     * keeps a single table for them, so a mod changing it would change it for all.
     */
    val strings: LuaTable by lazy {
        val g = Globals()
        g.load(BaseLib())
        g.load(PackageLib())
        g.load(StringLib())
        val lib = g.get("string") as LuaTable
        lib.rawset("dump", LuaValue.NIL)
        lib.rawset("format", Format())
        val rep = lib.get("rep")
        lib.rawset("rep", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val s = args.checkstring(1)
                val n = args.checkint(2).coerceAtLeast(0).toLong()
                val sep = if (args.isnoneornil(3)) 0 else args.checkstring(3).length()
                if (n * (s.length() + sep) > MAX_STRING) throw LuaError("string.rep would make a string of over ${MAX_STRING / 1024 / 1024} MB")
                return rep.invoke(args)
            }
        })
        val shared = ReadOnlyTable(lib)
        LuaString.s_metatable = ReadOnlyTable(LuaTable().apply { rawset(LuaValue.INDEX, shared) })
        shared
    }

    /** A fresh Lua world, its instructions counted against whatever [budget] gives (the call being run). */
    fun globals(budget: () -> Budget?): Globals {
        val strings = strings
        val g = Globals()
        g.load(BaseLib())
        g.load(PackageLib())
        g.load(Bit32Lib())
        g.load(TableLib())
        g.load(JseMathLib())
        g.load(DebugLib())
        val sethook = g.get("debug").get("sethook")
        LoadState.install(g)
        LuaC.install(g)
        g.set("string", strings)
        g.set("unpack", g.get("table").get("unpack"))
        for (name in listOf("debug", "package", "require", "dofile", "loadfile", "load", "loadstring", "collectgarbage", "module", "print")) {
            g.set(name, LuaValue.NIL)
        }
        val hook = object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                budget()?.check()
                return LuaValue.NONE
            }
        }
        sethook.invoke(LuaValue.varargsOf(arrayOf(hook, LuaValue.valueOf(""), LuaValue.valueOf(HOOK_EVERY))))
        return g
    }

    /**
     * `string.format` as C and Lua 5.2 have it. LuaJ's own cuts whole numbers to 32 bits ("%d" of 13409473500 gives
     * 524571612) and writes "%.0f" of large numbers as "1.34E17".
     */
    private class Format : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs {
            val f = bytes(args.checkstring(1))
            val out = ByteArrayOutputStream(f.size + 16)
            var arg = 2
            var i = 0
            while (i < f.size) {
                val c = f[i].toInt().toChar()
                if (c != '%') { out.write(f[i].toInt()); i++; continue }
                i++
                if (i < f.size && f[i].toInt().toChar() == '%') { out.write('%'.code); i++; continue }
                val flagsStart = i
                while (i < f.size && f[i].toInt().toChar() in "-+ #0") i++
                val flags = String(f, flagsStart, i - flagsStart, Charsets.ISO_8859_1)
                var width = -1
                val ws = i
                while (i < f.size && f[i].toInt().toChar().isDigit()) i++
                if (i > ws) width = String(f, ws, i - ws, Charsets.ISO_8859_1).toInt()
                var precision = -1
                if (i < f.size && f[i].toInt().toChar() == '.') {
                    i++
                    val ps = i
                    while (i < f.size && f[i].toInt().toChar().isDigit()) i++
                    precision = if (i > ps) String(f, ps, i - ps, Charsets.ISO_8859_1).toInt() else 0
                }
                if (flags.length > 5 || width > 99 || precision > 99) throw LuaError("invalid format (width or precision too long)")
                if (i >= f.size) throw LuaError("invalid conversion '%${String(f, flagsStart, f.size - flagsStart, Charsets.ISO_8859_1)}' to 'format'")
                val conv = f[i].toInt().toChar()
                i++
                val n = arg++
                when (conv) {
                    'd', 'i', 'u' -> {
                        val v = args.checknumber(n).todouble()
                        if (v.isNaN() || v.isInfinite()) throw LuaError("bad argument #$n to 'format' (number has no integer representation)")
                        out.write(integer(v.toLong(), 10, false, flags, width, precision))
                    }
                    'x', 'X', 'o' -> out.write(integer(args.checknumber(n).todouble().toLong(), if (conv == 'o') 8 else 16, conv == 'X', flags, width, precision))
                    'c' -> out.write(args.checkint(n))
                    'e', 'E', 'f', 'F', 'g', 'G' -> out.write(real(args.checknumber(n).todouble(), conv, flags, width, precision))
                    's' -> {
                        var s = bytes(tostring(args.arg(n)))
                        if (precision >= 0 && s.size > precision) s = s.copyOf(precision)
                        out.write(pad(s, width, '-' in flags, false))
                    }
                    'q' -> out.write(quote(bytes(args.checkstring(n))))
                    else -> throw LuaError("invalid option '%$conv' to 'format'")
                }
            }
            return LuaString.valueOf(out.toByteArray())
        }

        private fun tostring(v: LuaValue): LuaString {
            val h = v.metatag(LuaValue.TOSTRING)
            if (!h.isnil()) return h.call(v).checkstring()
            if (v.type() == LuaValue.TSTRING || v.type() == LuaValue.TNUMBER) return v.checkstring()
            return LuaValue.valueOf(v.tojstring())
        }

        private fun integer(v: Long, radix: Int, upper: Boolean, flags: String, width: Int, precision: Int): ByteArray {
            var digits = when (radix) {
                16 -> java.lang.Long.toHexString(v)
                8 -> java.lang.Long.toOctalString(v)
                else -> if (v == Long.MIN_VALUE) "9223372036854775808" else abs(v).toString()
            }
            if (upper) digits = digits.uppercase(Locale.ROOT)
            if (precision == 0 && v == 0L) digits = ""
            if (precision > digits.length) digits = "0".repeat(precision - digits.length) + digits
            val sign = when {
                radix == 10 && v < 0 -> "-"
                radix == 10 && '+' in flags -> "+"
                radix == 10 && ' ' in flags -> " "
                '#' in flags && radix == 16 && v != 0L -> if (upper) "0X" else "0x"
                '#' in flags && radix == 8 && !digits.startsWith("0") -> "0"
                else -> ""
            }
            return number(sign, digits, flags, width, zeroAllowed = precision < 0)
        }

        private fun real(v: Double, conv: Char, flags: String, width: Int, precision: Int): ByteArray {
            val upper = conv.isUpperCase()
            if (v.isNaN() || v.isInfinite()) {
                val word = if (v.isNaN()) "nan" else "inf"
                val sign = if (v < 0) "-" else if ('+' in flags) "+" else if (' ' in flags) " " else ""
                return number(sign, if (upper) word.uppercase(Locale.ROOT) else word, flags, width, zeroAllowed = false)
            }
            val p = if (precision < 0) 6 else precision
            val alt = '#' in flags
            val body = when (conv.lowercaseChar()) {
                'f' -> String.format(Locale.ROOT, "%.${p}f", abs(v))
                'e' -> String.format(Locale.ROOT, "%.${p}e", abs(v))
                else -> {
                    val pg = if (p == 0) 1 else p
                    val exp = if (v == 0.0) 0 else String.format(Locale.ROOT, "%.${pg - 1}e", abs(v)).substringAfter('e').toInt()
                    var s = if (exp < -4 || exp >= pg) String.format(Locale.ROOT, "%.${pg - 1}e", abs(v))
                    else String.format(Locale.ROOT, "%.${(pg - 1 - exp).coerceAtLeast(0)}f", abs(v))
                    if (!alt) {
                        val e = s.indexOf('e')
                        var mantissa = if (e >= 0) s.substring(0, e) else s
                        if ('.' in mantissa) mantissa = mantissa.trimEnd('0').trimEnd('.')
                        s = mantissa + (if (e >= 0) s.substring(e) else "")
                    }
                    s
                }
            }.let { if (upper) it.uppercase(Locale.ROOT) else it }
                .let { if (alt && '.' !in it && conv.lowercaseChar() != 'g') it.replaceFirst(Regex("^(\\d+)"), "$1.") else it }
            val negative = v < 0 || (v == 0.0 && 1 / v < 0)
            val sign = if (negative) "-" else if ('+' in flags) "+" else if (' ' in flags) " " else ""
            return number(sign, body, flags, width, zeroAllowed = true)
        }

        private fun number(sign: String, digits: String, flags: String, width: Int, zeroAllowed: Boolean): ByteArray {
            val len = sign.length + digits.length
            val s = when {
                width <= len -> sign + digits
                '-' in flags -> sign + digits + " ".repeat(width - len)
                '0' in flags && zeroAllowed -> sign + "0".repeat(width - len) + digits
                else -> " ".repeat(width - len) + sign + digits
            }
            return s.toByteArray(Charsets.ISO_8859_1)
        }

        private fun pad(s: ByteArray, width: Int, left: Boolean, zero: Boolean): ByteArray {
            if (width <= s.size) return s
            val fill = ByteArray(width - s.size) { (if (zero) '0' else ' ').code.toByte() }
            return if (left) s + fill else fill + s
        }

        private fun quote(s: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(s.size + 2)
            out.write('"'.code)
            for ((k, b) in s.withIndex()) {
                val c = b.toInt() and 0xFF
                when {
                    c == '"'.code || c == '\\'.code || c == '\n'.code -> { out.write('\\'.code); out.write(c) }
                    c == '\r'.code -> out.write("\\r".toByteArray())
                    c == 0 -> {
                        val next = s.getOrNull(k + 1)?.toInt()?.toChar()
                        out.write((if (next != null && next.isDigit()) "\\000" else "\\0").toByteArray())
                    }
                    c < 32 || c == 127 -> {
                        val next = s.getOrNull(k + 1)?.toInt()?.toChar()
                        out.write((if (next != null && next.isDigit()) "\\%03d".format(c) else "\\$c").toByteArray())
                    }
                    else -> out.write(c)
                }
            }
            out.write('"'.code)
            return out.toByteArray()
        }
    }
}

/** The bytes of a Lua string. */
internal fun bytes(s: LuaString): ByteArray = ByteArray(s.length()).also { s.copyInto(0, it, 0, it.size) }

internal fun bytes(v: LuaValue): ByteArray = bytes(v.checkstring())

// Text between Kotlin and Lua is always UTF-8. LuaJ's own conversions (LuaValue.valueOf(String), tojstring) write
// each half of a letter beyond U+FFFF as its own three bytes, which matches nothing a mod gets as UTF-8 (an emoji in
// the text read aloud) and garbles what it sends.

/** [s] as a Lua string of UTF-8. */
internal fun str(s: String): LuaString = LuaString.valueOf(s.toByteArray(Charsets.UTF_8))

/** A Lua string (or number) as text, its bytes read as UTF-8. */
internal fun text(v: LuaValue): String = String(bytes(v.checkstring()), Charsets.UTF_8)

/** Argument [i] as text: an error naming the argument if it isn't a string or number. */
internal fun Varargs.text(i: Int): String = String(bytes(checkstring(i)), Charsets.UTF_8)

internal fun Varargs.optText(i: Int, default: String): String = if (isnoneornil(i)) default else text(i)

internal fun Varargs.optTextOrNull(i: Int): String? = if (isnoneornil(i)) null else text(i)

internal fun LuaValue.optText(default: String): String = if (isnil()) default else text(this)

/** Anything as text, as tostring would write it (a string as UTF-8). */
internal fun display(v: LuaValue): String = if (v.type() == LuaValue.TSTRING) text(v) else v.tojstring()
