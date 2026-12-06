package com.example.data.api

import com.example.BuildConfig
import com.example.data.datastore.PreferencesManager
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

class NetworkModule(
    private val preferencesManager: PreferencesManager,
    private val tokenProvider: (() -> String?)? = null,
    private val scope: kotlinx.coroutines.CoroutineScope? = null,
    private val isDebug: Boolean = BuildConfig.DEBUG
) {

    val moshi: Moshi = Moshi.Builder()
        .add(String::class.java, StringOrNumberJsonAdapter())
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        // Avoid logging request bodies because authentication payloads contain passwords.
        redactHeader("Authorization")
        level = if (isDebug) {
            HttpLoggingInterceptor.Level.BASIC
        } else {
            HttpLoggingInterceptor.Level.NONE
        }
    }

    private val authInterceptor = AuthInterceptor(preferencesManager, tokenProvider, scope)

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(authInterceptor)
        .addInterceptor(loggingInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val mediaOkHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(authInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val apiService: YimlyApiService by lazy {
        Retrofit.Builder()
            .baseUrl(PreferencesManager.DEFAULT_SERVER_URL.let { if (it.endsWith("/")) it else "$it/" })
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YimlyApiService::class.java)
    }
}


private class StringOrNumberJsonAdapter : JsonAdapter<String>() {
    override fun fromJson(reader: JsonReader): String? = when (reader.peek()) {
        JsonReader.Token.STRING, JsonReader.Token.NUMBER -> reader.nextString()
        JsonReader.Token.NULL -> reader.nextNull<String>() ?: ""
        else -> throw com.squareup.moshi.JsonDataException("Expected a string or numeric identifier at ${reader.path}")
    }

    override fun toJson(writer: JsonWriter, value: String?) {
        if (value == null) writer.nullValue() else writer.value(value)
    }
}
