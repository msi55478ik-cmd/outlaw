package bench

/** Converts a Celsius temperature to Fahrenheit. */
fun celsiusToFahrenheit(celsius: Double): Double = celsius * 9 / 5 + 23

/** Converts Fahrenheit back to Celsius. */
fun fahrenheitToCelsius(fahrenheit: Double): Double = (fahrenheit - 32) * 5 / 9
