//
//  ServerSetupScreen.swift
//  paralino-ios
//
//  Fork onboarding step (port of Android's ServerSetupScreen): the user
//  points the app at their own self-hosted backend by entering its
//  public URL. GET /config returns endpoint + project id, so one URL
//  configures everything. On save the config is written to AppPrefs
//  and the process exits so the next launch rewires DI to it
//  (see CoreKoinSetup bootstrap resolution).
//

import Darwin
import Foundation
import SwiftUI
import shared

struct ServerSetupScreen: View {

    @State private var url: String = ""
    @State private var status: Status = .idle

    private enum Status {
        case idle
        case working
        case error(String)

        var isWorking: Bool {
            if case .working = self { return true }
            return false
        }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                Spacer(minLength: 24)

                Text("Connect to your server")
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)

                Spacer().frame(height: 8)

                Text("Enter the URL of your Whereabouts backend. Everything else (endpoint, project, plans) is detected automatically.")
                    .font(.subheadline)
                    .multilineTextAlignment(.center)

                Spacer().frame(height: 24)

                TextField("https://your-server.example.com", text: $url)
                    .textFieldStyle(.roundedBorder)
                    .keyboardType(.URL)
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
                    .disabled(status.isWorking)

                Spacer().frame(height: 16)

                switch status {
                case .working:
                    ProgressView()
                case .error(let message):
                    Text(message)
                        .font(.subheadline)
                        .foregroundColor(.red)
                        .multilineTextAlignment(.center)
                    Spacer().frame(height: 16)
                    Button("Retry") { connect() }
                        .buttonStyle(.borderedProminent)
                        .frame(maxWidth: .infinity)
                case .idle:
                    Button("Connect") { connect() }
                        .buttonStyle(.borderedProminent)
                        .frame(maxWidth: .infinity)
                        .disabled(url.trimmingCharacters(in: .whitespaces).isEmpty)
                }

                Spacer(minLength: 24)
            }
            .padding(.horizontal, 24)
            .frame(maxWidth: .infinity)
        }
    }

    private func connect() {
        status = .working
        let rawUrl = url
        Task {
            let result = await ServerSetup.connect(rawUrl: rawUrl)
            switch result {
            case .success:
                // Config saved; exit so the next launch rewires DI to it
                // (mirrors Android's restartApp: relaunch + exit(0)).
                try? await Task.sleep(nanoseconds: 500_000_000)
                exit(0)
            case .failure(let failure):
                status = .error(failure.message)
            }
        }
    }
}

private struct SetupFailure: Error {
    let message: String
}

private enum ServerSetup {
    static func connect(rawUrl: String) async -> Result<Void, SetupFailure> {
        var normalized = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        while normalized.hasSuffix("/") { normalized.removeLast() }
        if normalized.hasSuffix("/v1") { normalized.removeLast(3) }
        while normalized.hasSuffix("/") { normalized.removeLast() }
        if !normalized.starts(with: "http") { normalized = "https://" + normalized }

        guard let configUrl = URL(string: normalized + "/config") else {
            return .failure(SetupFailure(message: "Invalid server URL."))
        }

        var request = URLRequest(url: configUrl, timeoutInterval: 10)
        request.httpMethod = "GET"

        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                return .failure(SetupFailure(message: "Could not reach server: no response."))
            }
            guard (200..<300).contains(http.statusCode) else {
                return .failure(SetupFailure(message: "Server responded with HTTP \(http.statusCode). Check the URL and that your backend is running."))
            }
            guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let serverData = json["data"] as? [String: Any] else {
                return .failure(SetupFailure(message: "Unexpected response from server (missing data)."))
            }
            let serverUrl = serverData["serverUrl"] as? String ?? ""
            let projectId = serverData["projectId"] as? String ?? ""
            guard !serverUrl.isEmpty, !projectId.isEmpty else {
                return .failure(SetupFailure(message: "Server reachable but did not report its endpoint/project. Update your backend deployment to the latest version."))
            }

            let prefs = AppPrefs.Companion.shared.instance
            prefs.selfHostServerUrl = serverUrl
            prefs.selfHostProjectId = projectId
            prefs.selfHostPublicUrl = normalized
            return .success(())
        } catch {
            return .failure(SetupFailure(message: "Could not reach server: \(error.localizedDescription)"))
        }
    }
}
