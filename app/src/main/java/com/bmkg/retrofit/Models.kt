package com.bmkg.retrofit

data class WeatherData(
    val location: String = "",
    val forecasts: List<WeatherForecast> = emptyList()
)

data class WeatherForecast(
    val date: String,
    val time: String,
    val weather: String,
    val temperature: String,
    val humidity: String,
    val windSpeed: String
)