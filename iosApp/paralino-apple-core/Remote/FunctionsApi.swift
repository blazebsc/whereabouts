//
//  FunctionsApi.swift
//  paralino-ios
//

import Foundation
import shared

class FunctionsApi: IFunctionsApiIOS {

    let remoteModule: RemoteModule

    init(remoteModule: RemoteModule, deviceApiProvider: IDeviceApiProvider) {
        self.remoteModule = remoteModule
        super.init(deviceApiProvider: deviceApiProvider)
    }

    override func runAsync(function: ServerFunction, data: String?) async throws -> Payload<NSString> {
        return await remoteModule.execute { module in
            let result = try await self.createExecution(module: module, function: function, data: data, async: true)
            return NSString(string: result["$id"] as? String ?? "")
        }
    }

    override func runAndWait(function: ServerFunction, data: String?) async throws -> Payload<FunctionExecutionRaw> {
        return await remoteModule.execute { module in
            let result = try await self.createExecution(module: module, function: function, data: data, async: false)
            return FunctionExecutionRaw(
                id: result["$id"] as? String ?? "",
                functionId: result["resourceId"] as? String ?? function.functionId,
                status: result["status"] as? String ?? "completed",
                statusCode: Int32((result["responseStatusCode"] as? NSNumber)?.intValue ?? 0),
                response: result["responseBody"] as? String ?? "",
                errors: result["errors"] as? String ?? ""
            )
        }
    }

    /// POST /functions/{id}/executions — the server unwraps this into the inner route.
    private func createExecution(
        module: RemoteModule,
        function: ServerFunction,
        data: String?,
        async: Bool
    ) async throws -> [String: Any] {
        var body: [String: Any] = [
            "async": async,
            "path": function.path,
            "method": function.method,
            "headers": [self.clientHeader.first: self.clientHeader.second]
        ]
        if let data {
            body["body"] = data
        }
        return try await module.requestJson(
            method: "POST",
            path: "/functions/\(function.functionId)/executions",
            body: body
        )
    }
}
