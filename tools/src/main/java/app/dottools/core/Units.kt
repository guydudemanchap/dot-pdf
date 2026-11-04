package app.dottools.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

enum class Quantity(val title: String) {
    LENGTH("Length"),
    AREA("Area"),
    WEIGHT("Weight"),
    VOLUME("Volume"),
    TEMPERATURE("Temp"),
    SPEED("Speed"),
    NUMBER("Number"),
}

/** value in this unit → base unit: (value + offset) × factor. */
class MeasureUnit(
    val id: String,
    val name: String,
    val symbol: String,
    val quantity: Quantity,
    private val factor: Double,
    private val offset: Double = 0.0,
) {
    fun toBase(v: Double): Double = (v + offset) * factor
    fun fromBase(b: Double): Double = b / factor - offset
}

object Units {
    private const val SQFT = 0.09290304

    private fun u(q: Quantity, id: String, name: String, symbol: String, factor: Double, offset: Double = 0.0) =
        MeasureUnit(id, name, symbol, q, factor, offset)

    val all: List<MeasureUnit> = listOf(
        // Length, base metre.
        u(Quantity.LENGTH, "mm", "Millimetre", "mm", 0.001),
        u(Quantity.LENGTH, "cm", "Centimetre", "cm", 0.01),
        u(Quantity.LENGTH, "m", "Metre", "m", 1.0),
        u(Quantity.LENGTH, "km", "Kilometre", "km", 1000.0),
        u(Quantity.LENGTH, "in", "Inch", "in", 0.0254),
        u(Quantity.LENGTH, "ft", "Foot", "ft", 0.3048),
        u(Quantity.LENGTH, "yd", "Yard", "yd", 0.9144),
        u(Quantity.LENGTH, "mi", "Mile", "mi", 1609.344),
        u(Quantity.LENGTH, "nmi", "Nautical mile", "nmi", 1852.0),
        // Area, base square metre. Bengal land units: 1 bigha = 20 katha, 1 katha = 16 chhatak = 720 sq ft.
        u(Quantity.AREA, "sqft", "Square foot", "sq ft", SQFT),
        u(Quantity.AREA, "sqm", "Square metre", "m²", 1.0),
        u(Quantity.AREA, "sqyd", "Square yard", "sq yd", 0.83612736),
        u(Quantity.AREA, "chhatak", "Chhatak (WB)", "chhatak", 45 * SQFT),
        u(Quantity.AREA, "katha", "Katha (WB)", "katha", 720 * SQFT),
        u(Quantity.AREA, "decimal", "Decimal", "dec", 435.6 * SQFT),
        u(Quantity.AREA, "bigha", "Bigha (WB)", "bigha", 14_400 * SQFT),
        u(Quantity.AREA, "acre", "Acre", "acre", 4046.8564224),
        u(Quantity.AREA, "ha", "Hectare", "ha", 10_000.0),
        u(Quantity.AREA, "sqkm", "Square kilometre", "km²", 1_000_000.0),
        // Weight, base kilogram.
        u(Quantity.WEIGHT, "mg", "Milligram", "mg", 1e-6),
        u(Quantity.WEIGHT, "g", "Gram", "g", 1e-3),
        u(Quantity.WEIGHT, "kg", "Kilogram", "kg", 1.0),
        u(Quantity.WEIGHT, "quintal", "Quintal", "q", 100.0),
        u(Quantity.WEIGHT, "t", "Tonne", "t", 1000.0),
        u(Quantity.WEIGHT, "tola", "Tola", "tola", 0.0116638038),
        u(Quantity.WEIGHT, "oz", "Ounce", "oz", 0.028349523125),
        u(Quantity.WEIGHT, "lb", "Pound", "lb", 0.45359237),
        u(Quantity.WEIGHT, "st", "Stone", "st", 6.35029318),
        // Volume, base litre (US kitchen measures).
        u(Quantity.VOLUME, "ml", "Millilitre", "ml", 0.001),
        u(Quantity.VOLUME, "l", "Litre", "L", 1.0),
        u(Quantity.VOLUME, "m3", "Cubic metre", "m³", 1000.0),
        u(Quantity.VOLUME, "tsp", "Teaspoon", "tsp", 0.00492892159375),
        u(Quantity.VOLUME, "tbsp", "Tablespoon", "tbsp", 0.01478676478125),
        u(Quantity.VOLUME, "floz", "Fluid ounce", "fl oz", 0.0295735295625),
        u(Quantity.VOLUME, "cup", "Cup", "cup", 0.2365882365),
        u(Quantity.VOLUME, "pt", "Pint", "pt", 0.473176473),
        u(Quantity.VOLUME, "gal", "Gallon (US)", "gal", 3.785411784),
        u(Quantity.VOLUME, "galuk", "Gallon (UK)", "gal UK", 4.54609),
        // Temperature, base Celsius.
        u(Quantity.TEMPERATURE, "c", "Celsius", "°C", 1.0),
        u(Quantity.TEMPERATURE, "f", "Fahrenheit", "°F", 5.0 / 9.0, -32.0),
        u(Quantity.TEMPERATURE, "k", "Kelvin", "K", 1.0, -273.15),
        // Speed, base metre per second.
        u(Quantity.SPEED, "kmh", "Kilometre per hour", "km/h", 1.0 / 3.6),
        u(Quantity.SPEED, "ms", "Metre per second", "m/s", 1.0),
        u(Quantity.SPEED, "mph", "Mile per hour", "mph", 0.44704),
        u(Quantity.SPEED, "kn", "Knot", "kn", 1852.0 / 3600.0),
        // Big numbers, base one.
        u(Quantity.NUMBER, "one", "Number", "", 1.0),
        u(Quantity.NUMBER, "thousand", "Thousand", "K", 1e3),
        u(Quantity.NUMBER, "lakh", "Lakh", "L", 1e5),
        u(Quantity.NUMBER, "million", "Million", "M", 1e6),
        u(Quantity.NUMBER, "crore", "Crore", "Cr", 1e7),
        u(Quantity.NUMBER, "billion", "Billion", "B", 1e9),
        u(Quantity.NUMBER, "trillion", "Trillion", "T", 1e12),
    )

    fun of(q: Quantity): List<MeasureUnit> = all.filter { it.quantity == q }

    fun byId(id: String?): MeasureUnit? = all.firstOrNull { it.id == id }

    fun default(q: Quantity): MeasureUnit = when (q) {
        Quantity.LENGTH -> byId("cm")!!
        Quantity.AREA -> byId("sqft")!!
        Quantity.WEIGHT -> byId("kg")!!
        Quantity.VOLUME -> byId("l")!!
        Quantity.TEMPERATURE -> byId("c")!!
        Quantity.SPEED -> byId("kmh")!!
        Quantity.NUMBER -> byId("crore")!!
    }

    fun convert(v: Double, from: MeasureUnit, to: MeasureUnit): Double {
        require(from.quantity == to.quantity) { "Can't convert ${from.id} to ${to.id}" }
        return to.fromBase(from.toBase(v))
    }
}

object NumberText {
    /**
     * A readable number: up to [significant] significant digits, no trailing zeros, grouped
     * in thousands (12,345,678) or the Indian way (1,23,45,678). Very large or tiny values use e-notation.
     */
    fun format(v: Double, indian: Boolean = false, significant: Int = 7): String {
        if (v.isNaN() || v.isInfinite()) return "—"
        if (v == 0.0) return "0"
        val a = abs(v)
        if (a >= 1e15 || a < 1e-6) {
            val bd = BigDecimal(v).round(MathContext(4, RoundingMode.HALF_EVEN))
            val exp = bd.precision() - bd.scale() - 1
            val mantissa = bd.movePointLeft(exp).stripTrailingZeros().toPlainString()
            return "${mantissa}e$exp"
        }
        // Whole numbers keep every digit; the significant-digit limit only trims fractions.
        val bd = BigDecimal(v)
        val rounded = (
            if (a >= Math.pow(10.0, significant.toDouble())) {
                bd.setScale(0, RoundingMode.HALF_EVEN)
            } else {
                bd.round(MathContext(significant, RoundingMode.HALF_EVEN))
            }
            ).stripTrailingZeros()
        var plain = rounded.toPlainString()
        val negative = plain.startsWith("-")
        if (negative) plain = plain.substring(1)
        val dot = plain.indexOf('.')
        val intPart = if (dot >= 0) plain.substring(0, dot) else plain
        val frac = if (dot >= 0) plain.substring(dot) else ""
        val grouped = group(intPart, indian)
        val out = grouped + frac
        return if (negative && out.any { it in '1'..'9' }) "-$out" else out
    }

    fun group(digits: String, indian: Boolean): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder()
        val last3 = digits.substring(digits.length - 3)
        var head = digits.substring(0, digits.length - 3)
        val size = if (indian) 2 else 3
        val parts = ArrayList<String>()
        while (head.length > size) {
            parts.add(0, head.substring(head.length - size))
            head = head.substring(0, head.length - size)
        }
        if (head.isNotEmpty()) parts.add(0, head)
        for (p in parts) sb.append(p).append(',')
        sb.append(last3)
        return sb.toString()
    }

    /** 1.7 m → 5′ 7.0″ */
    fun feetInches(metres: Double): String {
        if (metres.isNaN() || metres.isInfinite()) return "—"
        val sign = if (metres < 0) "-" else ""
        val totalTenths = (abs(metres) / 0.0254 * 10).roundToLong()
        val feet = totalTenths / 120
        val tenths = totalTenths % 120
        return "$sign$feet′ ${tenths / 10}.${tenths % 10}″"
    }
}

/** What the converter's keypad has typed so far. Kept as text so "0.50" stays as typed. */
data class Entry(val text: String = "0") {
    val value: Double get() = text.toDoubleOrNull()?.takeIf { !it.isNaN() } ?: 0.0

    fun digit(d: Char): Entry {
        require(d in '0'..'9')
        if (digits() >= MAX_DIGITS) return this
        return when (text) {
            "0" -> Entry(d.toString())
            "-0" -> Entry("-$d")
            else -> Entry(text + d)
        }
    }

    fun dot(): Entry = if ('.' in text || digits() >= MAX_DIGITS) this else Entry("$text.")

    fun back(): Entry {
        val t = text.dropLast(1)
        return Entry(if (t.isEmpty() || t == "-") "0" else t)
    }

    fun negate(): Entry = if (text.startsWith("-")) Entry(text.substring(1)) else Entry("-$text")

    fun clear(): Entry = Entry()

    private fun digits() = text.count { it.isDigit() }

    companion object {
        const val MAX_DIGITS = 12

        /** A computed value as editable text, without e-notation or grouping. */
        fun of(v: Double): Entry {
            if (v.isNaN() || v.isInfinite()) return Entry()
            val bd = BigDecimal(v).round(MathContext(9, RoundingMode.HALF_EVEN)).stripTrailingZeros()
            var s = bd.toPlainString()
            if (s.count { it.isDigit() } > MAX_DIGITS) {
                s = BigDecimal(v).setScale(0, RoundingMode.HALF_EVEN).toPlainString()
            }
            if (s == "-0") s = "0"
            return Entry(s)
        }
    }
}

/** Whole and fractional feet of a length in metres, for a "5 ft 7 in" readout. */
fun splitFeet(metres: Double): Pair<Long, Double> {
    val inches = abs(metres) / 0.0254
    val ft = floor(inches / 12).toLong()
    return ft to (inches - ft * 12)
}
