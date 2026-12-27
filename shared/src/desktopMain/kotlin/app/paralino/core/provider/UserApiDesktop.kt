package app.paralino.core.provider

import app.paralino.core.models.raw.UserMeDataRaw
import app.paralino.core.models.raw.UserMeRaw
import app.paralino.core.models.user.UserSession
import app.paralino.core.repo.api.IUserApi

class UserApiDesktop constructor(
    private val remoteModule: RemoteModuleDesktop,
) : IUserApi {

    override suspend fun signUp(userName: String?, email: String, password: String): UserMeRaw {
        return remoteModule.execute {
            requestJson(
                method = "POST",
                path = "/account",
                body = mapOf(
                    "userId" to remoteModule.appConfig.resourceIds.uniqueIdPlaceholder,
                    "email" to email,
                    "password" to password,
                    "name" to userName
                )
            ).parseUser()
        }
    }

    override suspend fun login(email: String, password: String): UserSession {
        return remoteModule.execute {
            requestJson(
                method = "POST",
                path = "/account/sessions/email",
                body = mapOf("email" to email, "password" to password)
            ).parseSession()
        }
    }

    override suspend fun getCurrentSession(): UserSession {
        return remoteModule.execute {
            requestJson(method = "GET", path = "/account/sessions/current").parseSession()
        }
    }

    override suspend fun renewCurrentSession(): UserSession {
        return remoteModule.execute {
            requestJson(method = "PUT", path = "/account/sessions/current").parseSession()
        }
    }

    override suspend fun getAllSessions(): List<UserSession> {
        return remoteModule.execute {
            val response = requestJson(method = "GET", path = "/account/sessions")
            (response["sessions"] as? List<*>)?.mapNotNull { it as? Map<String, Any> }?.map { it.parseSession() }
                ?: emptyList()
        }
    }

    override suspend fun getMe(): UserMeRaw {
        return remoteModule.execute(forceLogoutOnError = true) {
            requestJson(method = "GET", path = "/account").parseUser()
        }
    }

    override suspend fun updateUserData(data: Map<String, Any>): UserMeRaw {
        return remoteModule.execute {
            requestJson(
                method = "PATCH",
                path = "/account/prefs",
                body = mapOf("prefs" to data)
            ).parseUser()
        }
    }

    override suspend fun changePassword(newPassword: String, oldPassword: String?, keepSessions: Boolean): UserMeRaw {
        return remoteModule.execute {
            requestJson(
                method = "PATCH",
                path = "/account/password",
                body = mapOf("password" to newPassword, "oldPassword" to oldPassword, "keepSessions" to keepSessions)
            ).parseUser()
        }
    }

    override suspend fun initResetPassword(email: String) {
        remoteModule.execute {
            requestJson(
                method = "POST",
                path = "/account/recovery",
                body = mapOf(
                    "email" to email,
                    "url" to remoteModule.appConfig.resourceIds.passwordResetUrl
                )
            )
        }
    }

    override suspend fun resetPassword(userId: String, secret: String, password: String) {
        remoteModule.execute {
            requestJson(
                method = "PUT",
                path = "/account/recovery",
                body = mapOf(
                    "userId" to userId,
                    "secret" to secret,
                    "password" to password
                )
            )
        }
    }

    override suspend fun initEmailVerification() {
        remoteModule.execute {
            requestJson(
                method = "POST",
                path = "/account/verification",
                body = mapOf("url" to remoteModule.appConfig.resourceIds.emailConfirmationUrl)
            )
        }
    }

    override suspend fun confirmEmail(userId: String, secret: String) {
        remoteModule.execute {
            requestJson(
                method = "PUT",
                path = "/account/verification",
                body = mapOf("userId" to userId, "secret" to secret)
            )
        }
    }

    override suspend fun updateEmail(email: String, password: String): UserMeRaw {
        return remoteModule.execute {
            requestJson(
                method = "PATCH",
                path = "/user/email",
                body = mapOf("email" to email, "password" to password)
            ).parseUser()
        }
    }

    override suspend fun deleteAccount() {
        remoteModule.execute {
            requestJson(method = "DELETE", path = "/user")
        }
    }

    override suspend fun logoutSession(sessionId: String) {
        remoteModule.execute {
            requestJson(method = "DELETE", path = "/account/sessions/$sessionId")
        }
    }

    override suspend fun logoutCurrentSession() {
        remoteModule.execute {
            requestJson(method = "DELETE", path = "/account/sessions/current")
        }
    }

    private fun Map<String, Any>.parseUser(): UserMeRaw {
        val prefs = (this["prefs"] as? Map<*, *>)
            ?.entries
            ?.mapNotNull { (k, v) -> if (v == null) null else k.toString() to v }
            ?.toMap()
            ?: emptyMap()
        return UserMeRaw(
            id = str("\$id"),
            email = str("email"),
            registration = str("registration"),
            emailVerification = this["emailVerification"] as? Boolean ?: false,
            passwordUpdate = this["passwordUpdate"] as? String,
            data = UserMeDataRaw.parseData(prefs)
        )
    }

    private fun Map<String, Any>.parseSession(): UserSession {
        return UserSession(
            id = str("\$id"),
            createdAt = str("\$createdAt"),
            updatedAt = str("\$updatedAt"),
            expire = str("expire"),
            provider = str("provider"),
            ip = str("ip"),
            osCode = str("osCode"),
            osName = str("osName"),
            osVersion = str("osVersion"),
            clientType = str("clientType"),
            clientCode = str("clientCode"),
            clientName = str("clientName"),
            clientVersion = str("clientVersion"),
            clientEngine = str("clientEngine"),
            clientEngineVersion = str("clientEngineVersion"),
            deviceName = str("deviceName"),
            deviceBrand = str("deviceBrand"),
            deviceModel = str("deviceModel"),
            countryCode = str("countryCode"),
            countryName = str("countryName"),
            current = this["current"] as? Boolean ?: false
        )
    }

    private fun Map<String, Any>.str(key: String): String = this[key] as? String ?: ""
}
