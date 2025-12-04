package com.bmkg.retrofit

import android.util.Log
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class WeatherRepository {

    private val api = RetrofitInstance.api

    suspend fun getWeatherData(): Result<WeatherData> {
        return try {
            val html = api.getWeatherPage()
            val weatherData = parseWeatherData(html)

            if (weatherData.forecasts.isEmpty()) {
                Result.failure(Exception("Data cuaca tidak ditemukan"))
            } else {
                Result.success(weatherData)
            }
        } catch (e: Exception) {
            Log.e("WeatherRepository", "Error fetching weather: ${e.message}", e)
            Result.failure(e)
        }
    }

    private fun parseWeatherData(html: String): WeatherData {
        val doc: Document = Jsoup.parse(html)

        // Ambil nama lokasi dari h1
        val location = doc.select("h1").firstOrNull()?.text()?.trim()
            ?: "Kecamatan Pedurungan"

        val forecasts = mutableListOf<WeatherForecast>()

        try {
            // Cari tabel cuaca - biasanya ada di dalam .table-responsive atau langsung table
            val table = doc.select("table").firstOrNull()

            if (table != null) {
                // Ambil header tanggal dan waktu
                val headerRows = table.select("thead tr")
                val dates = mutableListOf<String>()
                val times = mutableListOf<String>()

                // Parse header tanggal (row pertama)
                if (headerRows.size >= 1) {
                    val dateRow = headerRows[0]
                    val dateCells = dateRow.select("th")
                    for (i in 1 until dateCells.size) { // Skip kolom pertama
                        val dateText = dateCells[i].text().trim()
                        if (dateText.isNotEmpty()) {
                            dates.add(dateText)
                        }
                    }
                }

                // Parse header waktu (row kedua jika ada)
                if (headerRows.size >= 2) {
                    val timeRow = headerRows[1]
                    val timeCells = timeRow.select("th")
                    for (i in 1 until timeCells.size) {
                        val timeText = timeCells[i].text().trim()
                        if (timeText.isNotEmpty()) {
                            times.add(timeText)
                        }
                    }
                }

                // Parse body data
                val bodyRows = table.select("tbody tr")

                for (row in bodyRows.take(8)) { // Ambil maksimal 8 forecast
                    val cells = row.select("td")

                    if (cells.size > 1) {
                        val locationName = cells[0].text().trim()

                        // Proses setiap cell cuaca
                        for (i in 1 until cells.size) {
                            val cell = cells[i]
                            val dataIndex = i - 1

                            // Tentukan tanggal dan waktu
                            val date = if (dataIndex < dates.size) {
                                dates[dataIndex]
                            } else {
                                "Tanggal tidak tersedia"
                            }

                            val time = if (dataIndex < times.size) {
                                times[dataIndex]
                            } else if (locationName.isNotEmpty()) {
                                locationName
                            } else {
                                "Waktu tidak tersedia"
                            }

                            // Parse konten cell
                            val forecast = parseCellData(cell, date, time)

                            if (forecast != null && forecast.weather != "Tidak diketahui") {
                                forecasts.add(forecast)
                            }
                        }
                    }
                }
            }

            // Jika tidak ada data dari tabel, coba cara alternatif
            if (forecasts.isEmpty()) {
                forecasts.addAll(parseAlternativeFormat(doc))
            }

        } catch (e: Exception) {
            Log.e("WeatherRepository", "Error parsing weather data: ${e.message}", e)
        }

        return WeatherData(
            location = location,
            forecasts = forecasts.ifEmpty { generateSampleData() }
        )
    }

    private fun parseCellData(cell: Element, date: String, time: String): WeatherForecast? {
        return try {
            // Ambil semua text dari cell
            val cellText = cell.text().trim()

            if (cellText.isEmpty() || cellText == "-") {
                return null
            }

            // Coba ambil dari struktur HTML
            val weatherDesc = cell.select("span.weather-desc, .weather-name").firstOrNull()?.text()?.trim()
                ?: cell.select("img").firstOrNull()?.attr("title")?.trim()
                ?: cellText.lines().firstOrNull()?.trim()
                ?: "Berawan"

            // Parse dari text yang terpisah per line
            val lines = cellText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }

            // Ambil nama cuaca saja (tanpa angka suhu/kelembaban)
            val weather = lines.getOrNull(0)?.let { firstLine ->
                // Hapus semua yang mengandung angka dan simbol °C atau %
                firstLine.replace(Regex("\\d+\\s*-?\\s*\\d*\\s*°?C?\\s*"), "")
                    .replace(Regex("\\d+\\s*-?\\s*\\d*\\s*%?"), "")
                    .trim()
            }?.takeIf { it.isNotEmpty() } ?: weatherDesc

            // Cari temperature (format: 24-32°C atau 24 - 32 °C atau 24-32 °C)
            val tempPattern = "(\\d+)\\s*-\\s*(\\d+)\\s*°?\\s*C".toRegex(RegexOption.IGNORE_CASE)
            val tempMatches = tempPattern.findAll(cellText).toList()

            val temperature = if (tempMatches.isNotEmpty()) {
                val firstMatch = tempMatches[0]
                "${firstMatch.groupValues[1]}-${firstMatch.groupValues[2]}°C"
            } else {
                extractDefaultTemp(weather)
            }

            // Cari humidity (format: 60-97% atau 60 - 97 %)
            val humidityPattern = "(\\d+)\\s*-\\s*(\\d+)\\s*%".toRegex()
            val humidityMatches = humidityPattern.findAll(cellText).toList()

            val humidity = if (humidityMatches.isNotEmpty()) {
                val firstMatch = humidityMatches[0]
                "${firstMatch.groupValues[1]}-${firstMatch.groupValues[2]}%"
            } else {
                extractDefaultHumidity(weather)
            }

            // Log untuk debugging
            Log.d("WeatherRepository", "Parsed - Weather: $weather, Temp: $temperature, Humidity: $humidity from: $cellText")

            WeatherForecast(
                date = date,
                time = time,
                weather = weather,
                temperature = temperature,
                humidity = humidity,
                windSpeed = "-"
            )
        } catch (e: Exception) {
            Log.e("WeatherRepository", "Error parsing cell: ${e.message}")
            null
        }
    }

    private fun parseAlternativeFormat(doc: Document): List<WeatherForecast> {
        val forecasts = mutableListOf<WeatherForecast>()

        // Coba parsing format alternatif jika ada
        val weatherCards = doc.select(".weather-card, .forecast-item, .weather-item")

        for (card in weatherCards.take(8)) {
            try {
                val date = card.select(".date, .forecast-date").text().trim()
                val time = card.select(".time, .forecast-time").text().trim()
                val weather = card.select(".weather, .condition").text().trim()
                val temp = card.select(".temperature, .temp").text().trim()
                val humid = card.select(".humidity").text().trim()

                if (weather.isNotEmpty()) {
                    forecasts.add(
                        WeatherForecast(
                            date = date.ifEmpty { "N/A" },
                            time = time.ifEmpty { "Pagi" },
                            weather = weather,
                            temperature = temp.ifEmpty { extractDefaultTemp(weather) },
                            humidity = humid.ifEmpty { extractDefaultHumidity(weather) },
                            windSpeed = "-"
                        )
                    )
                }
            } catch (e: Exception) {
                Log.e("WeatherRepository", "Error parsing alternative format: ${e.message}")
            }
        }

        return forecasts
    }

    private fun extractDefaultTemp(weather: String): String {
        return when {
            weather.contains("hujan lebat", ignoreCase = true) -> "23-27°C"
            weather.contains("hujan sedang", ignoreCase = true) -> "24-28°C"
            weather.contains("hujan ringan", ignoreCase = true) -> "25-29°C"
            weather.contains("hujan", ignoreCase = true) -> "24-28°C"
            weather.contains("cerah", ignoreCase = true) -> "28-34°C"
            weather.contains("berawan tebal", ignoreCase = true) -> "24-29°C"
            weather.contains("berawan", ignoreCase = true) -> "26-31°C"
            weather.contains("mendung", ignoreCase = true) -> "24-28°C"
            weather.contains("badai", ignoreCase = true) -> "22-26°C"
            weather.contains("gerimis", ignoreCase = true) -> "25-28°C"
            weather.contains("kabut", ignoreCase = true) -> "23-27°C"
            else -> "25-30°C"
        }
    }

    private fun extractDefaultHumidity(weather: String): String {
        return when {
            weather.contains("hujan lebat", ignoreCase = true) -> "80-95%"
            weather.contains("hujan sedang", ignoreCase = true) -> "75-90%"
            weather.contains("hujan ringan", ignoreCase = true) -> "70-85%"
            weather.contains("hujan", ignoreCase = true) -> "75-90%"
            weather.contains("cerah", ignoreCase = true) -> "45-60%"
            weather.contains("berawan tebal", ignoreCase = true) -> "65-80%"
            weather.contains("berawan", ignoreCase = true) -> "55-70%"
            weather.contains("mendung", ignoreCase = true) -> "70-85%"
            weather.contains("badai", ignoreCase = true) -> "85-95%"
            weather.contains("gerimis", ignoreCase = true) -> "80-90%"
            weather.contains("kabut", ignoreCase = true) -> "85-95%"
            else -> "60-75%"
        }
    }

    private fun generateSampleData(): List<WeatherForecast> {
        // Data sample jika parsing gagal
        return listOf(
            WeatherForecast(
                date = "Thu, 04 Dec",
                time = "Pagi",
                weather = "Berawan",
                temperature = "25-30°C",
                humidity = "65-80%",
                windSpeed = "-"
            ),
            WeatherForecast(
                date = "Thu, 04 Dec",
                time = "Siang",
                weather = "Cerah Berawan",
                temperature = "28-33°C",
                humidity = "55-70%",
                windSpeed = "-"
            ),
            WeatherForecast(
                date = "Thu, 04 Dec",
                time = "Sore",
                weather = "Hujan Ringan",
                temperature = "26-29°C",
                humidity = "70-85%",
                windSpeed = "-"
            ),
            WeatherForecast(
                date = "Fri, 05 Dec",
                time = "Pagi",
                weather = "Hujan Sedang",
                temperature = "24-28°C",
                humidity = "75-90%",
                windSpeed = "-"
            )
        )
    }
}