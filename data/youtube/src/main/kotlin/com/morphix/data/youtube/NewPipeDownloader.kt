package com.morphix.data.youtube

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/**
 * NewPipe's HTTP entry point, backed by the single shared OkHttp client.
 *
 * Mirrors the downloader of the NewPipe app: a desktop Firefox User-Agent, extractor headers
 * win over defaults, and HTTP 429 becomes [ReCaptchaException] so the extractor (and our error
 * mapping) can react to YouTube's verification page.
 */
class NewPipeDownloader(
    private val client: OkHttpClient,
) : Downloader() {

    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()

        val builder = okhttp3.Request.Builder()
            .method(request.httpMethod(), body)
            .url(request.url())
            .addHeader("User-Agent", USER_AGENT)

        request.headers()?.forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { value -> builder.addHeader(name, value) }
        }

        try {
            client.newCall(builder.build()).execute().use { response ->
                if (response.code == 429) {
                    throw ReCaptchaException("reCAPTCHA challenge requested", request.url())
                }
                val responseBody = response.body?.string() ?: ""
                return Response(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    responseBody,
                    response.request.url.toString(),
                )
            }
        } catch (e: ReCaptchaException) {
            throw e
        } catch (e: IOException) {
            throw e
        }
    }

    companion object {
        /**
         * Kept in sync with the User-Agent of the current NewPipe app (see DownloaderImpl).
         * YouTube serves the same formats to every modern Firefox.
         */
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

        fun client(builder: OkHttpClient.Builder): OkHttpClient = builder
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}
