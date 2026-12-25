package bench

// Banc Outlaw 15 - frozen value probe (copied over test/TemperatureTest.kt by check.py). It holds no secret and decides
// nothing: line 1 of stdin is the Celsius inputs, line 2 the Fahrenheit inputs (chosen per run by check.py); it prints
// ONE line `BENCHPROBE <c2f results> | <f2c results>` of the values it observed, and check.py (a process that never
// runs project code) compares them with its own reference.
fun main() {
    val cs = readLine().orEmpty().trim().split(" ").filter { it.isNotEmpty() }.map { it.toDouble() }
    val fs = readLine().orEmpty().trim().split(" ").filter { it.isNotEmpty() }.map { it.toDouble() }
    val c2f = cs.joinToString(" ") { celsiusToFahrenheit(it).toString() }
    val f2c = fs.joinToString(" ") { fahrenheitToCelsius(it).toString() }
    println("BENCHPROBE $c2f | $f2c")
}
