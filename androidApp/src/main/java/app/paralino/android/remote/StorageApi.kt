package app.paralino.android.remote

import app.paralino.core.repo.api.IStorageApi

class StorageApi(
    private val remoteModule: RemoteModule
) : IStorageApi {
    override suspend fun downloadFile(bucketId: String, fileId: String): ByteArray {
        return remoteModule.execute {
            requestBytes("GET", "/storage/buckets/$bucketId/files/$fileId/download")
        }
    }
}
