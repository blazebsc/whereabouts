//
//  RealtimeApi.swift
//  paralino-ios
//

import Foundation
import shared

/**
 * Realtime subscription over WebSocket. The standalone server does not
 * implement a realtime endpoint (data flows through periodic sync), so a
 * failed connect simply yields no events — same net effect as the SDK's
 * retrying socket against an absent endpoint, minus the log spam.
 */
class RealtimeApi: IRealtimeApiIOS {

    let remoteModule: RemoteModule

    init(remoteModule: RemoteModule) {
        self.remoteModule = remoteModule
    }

    func subscribeToChannels(
        channels: [String],
        onResult: @escaping (RealtimeResponse<NSDictionary>) -> Void
    ) async throws -> Payload<RealtimeSubscriptionCallbackIOS> {
        nonisolated(unsafe) let onResult = onResult
        return await remoteModule.execute { module in
            let wsBase = module.baseUrl
                .replacingOccurrences(of: "https://", with: "wss://")
                .replacingOccurrences(of: "http://", with: "ws://")
            let channelAllowed = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~")
            let channelQuery = channels
                .map { "&channels[]=\($0.addingPercentEncoding(withAllowedCharacters: channelAllowed) ?? $0)" }
                .joined()
            guard let url = URL(string: "\(wsBase)/realtime?project=\(module.appConfig.projectId)\(channelQuery)") else {
                return RealtimeSubscriptionCallbackIOS {}
            }

            var request = URLRequest(url: url)
            // Parity with Android/Desktop: the handshake carries the stored
            // session cookie (their transports use the shared cookie jar).
            if let cookie = module.cookieHeader(for: url) {
                request.setValue(cookie, forHTTPHeaderField: "Cookie")
            }

            let task = URLSession.shared.webSocketTask(with: request)
            task.resume()

            // Parity with Android onOpen: send the subscribe frame.
            Task {
                let rows: [[String: Any]] = channels.map { channel in
                    ["subscriptionId": "", "channels": [channel], "queries": [String]()]
                }
                if let data = try? JSONSerialization.data(withJSONObject: ["type": "subscribe", "data": rows]),
                   let text = String(data: data, encoding: .utf8) {
                    try? await task.send(.string(text))
                }
            }

            let receiveLoop = Task {
                while !Task.isCancelled {
                    do {
                        let message = try await task.receive()
                        let text: String
                        switch message {
                        case .string(let string):
                            text = string
                        case .data(let data):
                            text = String(data: data, encoding: .utf8) ?? ""
                        @unknown default:
                            continue
                        }
                        guard let data = text.data(using: .utf8),
                              let parsed = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                              let payloadData = parsed["data"] as? [String: Any],
                              let events = payloadData["events"] as? [String],
                              let eventChannels = payloadData["channels"] as? [String],
                              !events.isEmpty, !eventChannels.isEmpty else {
                            continue
                        }
                        onResult(
                            RealtimeResponse(
                                events: events,
                                channels: eventChannels,
                                timestamp: payloadData["timestamp"] as? String ?? "",
                                payload: NSDictionary(dictionary: payloadData["payload"] as? [String: Any] ?? [:])
                            )
                        )
                    } catch {
                        break
                    }
                }
            }

            return RealtimeSubscriptionCallbackIOS {
                receiveLoop.cancel()
                task.cancel(with: .goingAway, reason: nil)
            }
        }
    }
}
