package com.fam.app.data

import com.fam.app.core.db.EndpointDao
import com.fam.app.core.db.EndpointEntity
import com.fam.app.core.network.AuthDto
import com.fam.app.core.network.CredentialsDto
import com.fam.app.core.secure.SecretStore
import javax.inject.Inject
import javax.inject.Singleton

/** This device's identity on each endpoint (ONB-03): user id in Room, token in [SecretStore]. */
@Singleton
class Identities @Inject constructor(
    private val endpoints: EndpointDao,
    private val secrets: SecretStore,
) {
    suspend fun auth(endpoint: String): AuthDto? {
        val e = endpoints.get(endpoint) ?: return null
        val tok = secrets.token(endpoint) ?: return null
        return AuthDto(e.userId, tok)
    }

    suspend fun userId(endpoint: String): String? = endpoints.get(endpoint)?.userId

    suspend fun save(endpoint: String, cred: CredentialsDto) {
        secrets.putToken(endpoint, cred.tok)
        endpoints.upsert(EndpointEntity(endpoint, cred.uid))
    }

    suspend fun forget(endpoint: String) {
        endpoints.delete(endpoint)
        secrets.remove(endpoint)
    }

    suspend fun all(): List<EndpointEntity> = endpoints.all()
}
