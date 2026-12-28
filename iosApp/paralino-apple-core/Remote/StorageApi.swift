//
//  StorageApi.swift
//  paralino-apple-core
//
//  Encrypted blob download from the self-hosted server.
//

import Foundation
import shared

class StorageApi: IStorageApiIOS {

    let remoteModule: RemoteModule

    init(remoteModule: RemoteModule) {
        self.remoteModule = remoteModule
    }

    func downloadFile(bucketId: String, fileId: String) async throws -> Payload<NSData> {
        return await remoteModule.execute { module in
            let data = try await module.requestData(
                method: "GET",
                path: "/storage/buckets/\(bucketId)/files/\(fileId)/download"
            )
            return NSData(data: data)
        }
    }
}
