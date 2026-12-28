//
//  RemoteModule.swift
//  paralino-ios
//
//  URLSession transport for the self-hosted server (the fork's standalone
//  backend, served on /v1: cookies persist in the app-group
//  UserDefaults so main app and extensions share the session.
//

import Foundation
import shared

struct HttpStatusError: Error {
    let code: Int
    let type: String?
    let response: String
}

class RemoteModule: IRemoteModule {

    let sessionMonitor: UserSessionMonitor
    let appConfig: AppConfigRepository
    let networkQualityMonitor: NetworkQualityMonitor

    init(
        sessionMonitor: UserSessionMonitor,
        appConfig: AppConfigRepository,
        networkQualityMonitor: NetworkQualityMonitor
    ) {
        self.sessionMonitor = sessionMonitor
        self.appConfig = appConfig
        self.networkQualityMonitor = networkQualityMonitor
    }

    // {serverUrl}/v1 — ApiServerConfig.endpoint already carries the prefix
    var baseUrl: String {
        var url = appConfig.endpoint
        while url.hasSuffix("/") { url.removeLast() }
        return url
    }

    private var cookieDefaults: UserDefaults {
        let systemBundleId = Bundle.main.bundleIdentifier ?? "app.whereabouts.ios"
        let bundleId = systemBundleId.starts(with: "app.whereabouts.ios.test") ? "app.whereabouts.ios.test" : "app.whereabouts.ios"
        return UserDefaults(suiteName: "group.\(bundleId)") ?? .standard
    }

    /// Stored-session Cookie header for [url], or nil when there is none.
    /// Used by the realtime WebSocket handshake (parity with the cookie
    /// jar on Android/Desktop transports).
    func cookieHeader(for url: URL) -> String? {
        let cookies = loadCookies(for: url)
        guard !cookies.isEmpty else { return nil }
        return cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
    }

    private func loadCookies(for url: URL) -> [HTTPCookie] {
        guard let host = url.host,
              let raw = cookieDefaults.string(forKey: host), !raw.isEmpty else {
            return []
        }
        return raw.split(separator: ";").compactMap { pair in
            let parts = pair.split(separator: "=", maxSplits: 1)
            guard parts.count == 2 else { return nil }
            return HTTPCookie(properties: [
                .name: parts[0].trimmingCharacters(in: .whitespaces),
                .value: parts[1].trimmingCharacters(in: .whitespaces),
                .domain: host,
                .path: "/"
            ])
        }
    }

    private func saveCookies(from response: HTTPURLResponse, for url: URL) {
        guard let host = url.host else { return }
        // Multiple Set-Cookie headers arrive as an [String] array in
        // allHeaderFields; stringifying the whole dictionary mangles them
        // ("(\"a=1\", \"b=2\")") so parse each cookie string separately.
        var cookies: [HTTPCookie] = []
        if let values = response.allHeaderFields["Set-Cookie"] as? [String] {
            for single in values {
                cookies += HTTPCookie.cookies(
                    withResponseHeaderFields: ["Set-Cookie": single],
                    for: url
                )
            }
        } else if let single = response.value(forHTTPHeaderField: "Set-Cookie") {
            cookies = HTTPCookie.cookies(
                withResponseHeaderFields: ["Set-Cookie": single],
                for: url
            )
        }
        guard !cookies.isEmpty else { return }
        var stored: [String: String] = [:]
        if let raw = cookieDefaults.string(forKey: host) {
            for pair in raw.split(separator: ";") {
                let parts = pair.split(separator: "=", maxSplits: 1)
                if parts.count == 2 {
                    stored[parts[0].trimmingCharacters(in: .whitespaces)] =
                        parts[1].trimmingCharacters(in: .whitespaces)
                }
            }
        }
        cookies.forEach { cookie in
            if cookie.value.isEmpty {
                stored.removeValue(forKey: cookie.name)
            } else {
                stored[cookie.name] = cookie.value
            }
        }
        cookieDefaults.set(
            stored.map { "\($0.key)=\($0.value)" }.joined(separator: "; "),
            forKey: host
        )
    }

    /// One JSON request against the server. [path] is relative to the /v1
    /// base (e.g. "/account"). Returns the response JSON object.
    func requestJson(
        method: String,
        path: String,
        body: [String: Any]? = nil,
        query: [(String, String)] = []
    ) async throws -> [String: Any] {
        guard var components = URLComponents(string: baseUrl) else {
            throw HttpStatusError(code: 0, type: nil, response: "Invalid URL")
        }
        // path setter percent-encodes illegal characters (ids with spaces
        // etc.) instead of trapping on a force-unwrapped URLComponents.
        components.path = components.path + path
        if !query.isEmpty {
            components.queryItems = query.map { URLQueryItem(name: $0.0, value: $0.1) }
        }
        guard let url = components.url else {
            throw HttpStatusError(code: 0, type: nil, response: "Invalid URL")
        }

        var request = URLRequest(url: url, timeoutInterval: 20)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "accept")
        let cookies = loadCookies(for: url)
        if !cookies.isEmpty {
            request.setValue(
                cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; "),
                forHTTPHeaderField: "Cookie"
            )
        }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        } else if ["POST", "PUT", "PATCH"].contains(method) {
            // Parity with Android/Desktop: body-less writes still send {}
            // with a JSON content type (e.g. PUT /account/sessions/current).
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = Data("{}".utf8)
        }

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw HttpStatusError(code: 0, type: nil, response: "No response")
        }
        saveCookies(from: http, for: url)

        let text = String(data: data, encoding: .utf8) ?? ""
        guard (200..<300).contains(http.statusCode) else {
            throw HttpStatusError(code: http.statusCode, type: parseErrorType(text), response: text)
        }
        if text.isEmpty { return [:] }
        return (try JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    /// Raw binary download (encrypted images). Same cookie handling/errors
    /// as requestJson.
    func requestData(
        method: String,
        path: String,
        query: [(String, String)] = []
    ) async throws -> Data {
        guard var components = URLComponents(string: baseUrl) else {
            throw HttpStatusError(code: 0, type: nil, response: "Invalid URL")
        }
        components.path = components.path + path
        if !query.isEmpty {
            components.queryItems = query.map { URLQueryItem(name: $0.0, value: $0.1) }
        }
        guard let url = components.url else {
            throw HttpStatusError(code: 0, type: nil, response: "Invalid URL")
        }
        var request = URLRequest(url: url, timeoutInterval: 20)
        request.httpMethod = method
        let cookies = loadCookies(for: url)
        if !cookies.isEmpty {
            request.setValue(
                cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; "),
                forHTTPHeaderField: "Cookie"
            )
        }
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw HttpStatusError(code: 0, type: nil, response: "No response")
        }
        saveCookies(from: http, for: url)
        guard (200..<300).contains(http.statusCode) else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw HttpStatusError(code: http.statusCode, type: parseErrorType(text), response: text)
        }
        return data
    }

    private func parseErrorType(_ text: String) -> String? {
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        return obj["type"] as? String
    }

    func execute<T>(
        userApi: Bool = false,
        action: @escaping (RemoteModule) async throws -> T
    ) async -> Payload<T> {
        let key = UUID().uuidString
        networkQualityMonitor.addEntry(key: key)

        do {
            let result: T
            do {
                result = try await action(self)
            } catch {
                if error.isConnectionError {
                    // Retry logic for connection errors
                    try await Task.sleep(nanoseconds: 200_000_000) // 200ms
                    result = try await action(self)
                } else {
                    throw error
                }
            }

            // Mark successful completion in network monitor
            networkQualityMonitor.stopEntry(key: key, errorType: nil)
            return PayloadSuccess(data: result)
        } catch let error {
            // Identify and process specific error types
            if error.isSocketTimeout {
                networkQualityMonitor.stopEntry(key: key, errorType: .timeout)
            } else if error.isConnectionError {
                networkQualityMonitor.stopEntry(key: key, errorType: .unknownHost)
            } else {
                networkQualityMonitor.stopEntry(key: key, errorType: .other)
            }

            // Map and process the exception
            let mappedError = mapError(error: error, userApi: userApi)
            sessionMonitor.processNetworkError(error: mappedError)

            return PayloadError(exception: mappedError)
        }
    }

    func executeUserApi<T>(action: @escaping (RemoteModule) async throws -> T) async -> Payload<T> {
        return await execute(userApi: true, action: action)
    }

    func mapError(error: Error, userApi: Bool = false) -> KotlinException {
        switch error {
        case let error as HttpStatusError: return BaseRemoteException.companion.fromCode(
            code: KotlinInt(int: Int32(error.code)),
            message: "HTTP \(error.code): \(error.response)",
            cause: KotlinException(message: error.response),
            type: error.type ?? (userApi ? "general_unauthorized_scope" : nil)
        )
        case let error as URLError where error.code == .timedOut:
            return TimeoutException(message: error.localizedDescription, cause: nil)
        case let error as URLError:
            return RemoteConnectionException(message: error.localizedDescription, code: nil, cause: nil)
        default: return KotlinException(message: String(describing: error))
    }
}

}

extension Error {
    var isConnectionError: Bool {
        let nsError = self as NSError
        return nsError.domain == NSURLErrorDomain &&
               (nsError.code == NSURLErrorNotConnectedToInternet
                || nsError.code == NSURLErrorCannotFindHost
                || nsError.code == NSURLErrorNetworkConnectionLost
                || nsError.code == NSURLErrorDNSLookupFailed)
    }

    var isSocketTimeout: Bool {
        let nsError = self as NSError
        return nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorTimedOut
    }
}
