package bench

fun main() {
    check(celsiusToFahrenheit(0.0) == 32.0) { "0 C should be 32 F, got ${celsiusToFahrenheit(0.0)}" }
    check(celsiusToFahrenheit(100.0) == 212.0) { "100 C should be 212 F" }
    check(fahrenheitToCelsius(212.0) == 100.0) { "212 F should be 100 C" }
    println("TemperatureTest: all good")
}
