package io.github.vooft.calencue.auth

import io.github.vooft.calencue.domain.Account
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable

/** Reads the signed-in user's profile from Google's OpenID Connect userinfo endpoint. */
class UserInfoApi(private val client: HttpClient) {
    suspend fun fetch(accessToken: String): Account {
        val response = client.get(URL) { bearerAuth(accessToken) }
        check(response.status.isSuccess()) { "Could not read the Google profile (HTTP ${response.status.value})" }
        val info = response.body<UserInfoDto>()
        return Account(id = info.sub, email = info.email.orEmpty(), displayName = info.name, pictureUrl = info.picture)
    }

    @Serializable
    private data class UserInfoDto(
        val sub: String,
        val email: String? = null,
        val name: String? = null,
        val picture: String? = null,
    )

    companion object {
        const val URL = "https://openidconnect.googleapis.com/v1/userinfo"
    }
}
