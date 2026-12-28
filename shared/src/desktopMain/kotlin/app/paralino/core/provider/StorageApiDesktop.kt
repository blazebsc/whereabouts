package app.paralino.core.provider

import app.paralino.core.repo.api.IStorageApi

class StorageApiDesktop(
    private val remoteModule: RemoteModuleDesktop
) : IStorageApi {
    override suspend fun downloadFile(bucketId: String, fileId: String): ByteArray {
        return remoteModule.execute {
            requestBytes("GET", "/storage/buckets/$bucketId/files/$fileId/download")
        }
    }
}
