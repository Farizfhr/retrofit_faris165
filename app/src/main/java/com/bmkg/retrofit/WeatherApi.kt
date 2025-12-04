package com.bmkg.retrofit

import retrofit2.http.GET

interface WeatherApi {
    @GET("cuaca/prakiraan-cuaca/33.74.06")
    suspend fun getWeatherPage(): String
}