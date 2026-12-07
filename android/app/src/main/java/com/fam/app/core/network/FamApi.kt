package com.fam.app.core.network

import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Url

/**
 * Every action is a POST of the envelope to the endpoint's /exec URL.
 * The URL is per call because each group can live on a different endpoint (decision D9).
 * Apps Script replies 302 → script.googleusercontent.com; OkHttp follows it as a GET. Keep redirects on.
 */
interface FamApi {
    @POST
    suspend fun post(@Url url: String, @Body body: ApiRequest): Envelope
}
