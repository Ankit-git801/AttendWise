package com.ankit.attendwise.data.remote

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitClient {
    // LIVE PRODUCTION BACKEND (Render Cloud Server)
    private const val BASE_URL = "https://attendwise-backend-ywya.onrender.com/"
    
    private var authToken: String? = null

    fun setAuthToken(token: String?) {
        authToken = token
    }

    // Invoked when the server rejects our token (expired or invalid) so the app can sign the user out
    var onSessionExpired: (() -> Unit)? = null

    private val authInterceptor = Interceptor { chain ->
        val token = authToken
        val requestBuilder = chain.request().newBuilder()
        token?.let {
            requestBuilder.addHeader("Authorization", "Bearer $it")
        }
        val response = chain.proceed(requestBuilder.build())
        if (token != null && response.code == 401) {
            onSessionExpired?.invoke()
        }
        response
    }

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        // BODY logging in release would leak tokens to logcat and dump multi-MB uploads
        level = if (com.ankit.attendwise.BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
    }

    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(authInterceptor)
        .addInterceptor(loggingInterceptor)
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS) // AI timetable parsing + Render cold start can exceed 60s
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val api: AttendWiseApi by lazy {
        retrofit.create(AttendWiseApi::class.java)
    }
}
