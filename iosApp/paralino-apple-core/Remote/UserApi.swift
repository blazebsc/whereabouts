//
//  UserApi.swift
//  paralino-ios
//

import Foundation
import shared

class UserApi: IUserApiIOS {

    let remoteModule: RemoteModule

    init(remoteModule: RemoteModule) {
        self.remoteModule = remoteModule
    }

    func changePassword(newPassword: String, oldPassword: String?) async throws -> Payload<UserMeRaw> {
        return await remoteModule.executeUserApi { module in
            var body: [String: Any] = ["password": newPassword]
            if let oldPassword {
                body["oldPassword"] = oldPassword
            }
            return try await module.requestJson(
                method: "PATCH",
                path: "/account/password",
                body: body
            ).parseUser()
        }
    }

    func confirmEmail(userId: String, secret: String) async throws -> Payload<KotlinUnit> {
        await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(
                method: "PUT",
                path: "/account/verification",
                body: ["userId": userId, "secret": secret]
            )
            return KotlinUnit()
        }
    }

    func deleteAccount() async throws -> Payload<KotlinUnit> {
        await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(method: "DELETE", path: "/user")
            return KotlinUnit()
        }
    }

    func getAllSessions() async throws -> Payload<NSArray> {
        return await remoteModule.executeUserApi { module in
            let response = try await module.requestJson(method: "GET", path: "/account/sessions")
            let sessions = (response["sessions"] as? [[String: Any]]) ?? []
            return NSArray(array: sessions.map { $0.parseSession() })
        }
    }

    func getCurrentSession() async throws -> Payload<UserSession> {
        return await remoteModule.executeUserApi { module in
            try await module.requestJson(method: "GET", path: "/account/sessions/current").parseSession()
        }
    }

    func renewCurrentSession() async throws -> Payload<UserSession> {
        return await remoteModule.executeUserApi { module in
            try await module.requestJson(method: "PUT", path: "/account/sessions/current").parseSession()
        }
    }

    func getMe() async throws -> Payload<UserMeRaw> {
        return await remoteModule.executeUserApi { module in
            try await module.requestJson(method: "GET", path: "/account").parseUser()
        }
    }

    func doInitEmailVerification() async throws -> Payload<KotlinUnit> {
        return await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(
                method: "POST",
                path: "/account/verification",
                body: ["url": module.appConfig.resourceIds.emailConfirmationUrl]
            )
            return KotlinUnit()
        }
    }

    func doInitResetPassword(email: String) async throws -> Payload<KotlinUnit> {
        return await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(
                method: "POST",
                path: "/account/recovery",
                body: ["email": email, "url": module.appConfig.resourceIds.passwordResetUrl]
            )
            return KotlinUnit()
        }
    }

    func login(email: String, password: String) async throws -> Payload<UserSession> {
        return await remoteModule.executeUserApi { module in
            try await module.requestJson(
                method: "POST",
                path: "/account/sessions/email",
                body: ["email": email, "password": password]
            ).parseSession()
        }
    }

    func resetPassword(userId: String, secret: String, password: String) async throws -> Payload<KotlinUnit> {
        await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(
                method: "PUT",
                path: "/account/recovery",
                body: ["userId": userId, "secret": secret, "password": password]
            )
            return KotlinUnit()
        }
    }

    func signUp(userName: String?, email: String, password: String) async throws -> Payload<UserMeRaw> {
        return await remoteModule.executeUserApi { module in
            var body: [String: Any] = [
                "userId": module.appConfig.resourceIds.uniqueIdPlaceholder,
                "email": email,
                "password": password
            ]
            if let userName {
                body["name"] = userName
            }
            return try await module.requestJson(
                method: "POST",
                path: "/account",
                body: body
            ).parseUser()
        }
    }

    func updateEmail(email: String, password: String) async throws -> Payload<UserMeRaw> {
        return await remoteModule.executeUserApi { module in
            try await module.requestJson(
                method: "PATCH",
                path: "/user/email",
                body: ["email": email, "password": password]
            ).parseUser()
        }
    }

    func updateUserData(data: [String : Any]) async throws -> Payload<UserMeRaw> {
        // Prefs come from Kotlin and are not mutated after this call.
        nonisolated(unsafe) let prefs = data
        return await remoteModule.executeUserApi { module in
            try await module.requestJson(
                method: "PATCH",
                path: "/account/prefs",
                body: ["prefs": prefs]
            ).parseUser()
        }
    }

    func logoutCurrentSession() async throws -> Payload<KotlinUnit> {
        await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(method: "DELETE", path: "/account/sessions/current")
            return KotlinUnit()
        }
    }

    func logoutSession(sessionId: String) async throws -> Payload<KotlinUnit> {
        await remoteModule.executeUserApi { module in
            _ = try await module.requestJson(method: "DELETE", path: "/account/sessions/\(sessionId)")
            return KotlinUnit()
        }
    }
}

private extension Dictionary where Key == String, Value == Any {
    func parseUser() -> UserMeRaw {
        let prefs = (self["prefs"] as? [String: Any]) ?? [:]
        return UserMeRaw(
            id: self["$id"] as? String ?? "",
            email: self["email"] as? String ?? "",
            registration: self["registration"] as? String ?? "",
            emailVerification: self["emailVerification"] as? Bool ?? false,
            passwordUpdate: self["passwordUpdate"] as? String,
            data: UserMeDataRaw.companion.parseData(prefs: prefs)
        )
    }

    func parseSession() -> UserSession {
        func str(_ key: String) -> String { self[key] as? String ?? "" }
        return UserSession(
            id: str("$id"),
            createdAt: str("$createdAt"),
            updatedAt: str("$updatedAt"),
            expire: str("expire"),
            provider: str("provider"),
            ip: str("ip"),
            osCode: str("osCode"),
            osName: str("osName"),
            osVersion: str("osVersion"),
            clientType: str("clientType"),
            clientCode: str("clientCode"),
            clientName: str("clientName"),
            clientVersion: str("clientVersion"),
            clientEngine: str("clientEngine"),
            clientEngineVersion: str("clientEngineVersion"),
            deviceName: str("deviceName"),
            deviceBrand: str("deviceBrand"),
            deviceModel: str("deviceModel"),
            countryCode: str("countryCode"),
            countryName: str("countryName"),
            current: self["current"] as? Bool ?? false
        )
    }
}
