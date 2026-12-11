package app.paralino.core.provider

import app.paralino.core.models.base.BackendDatabaseType
import app.paralino.core.repo.api.BackendQuery
import app.paralino.core.repo.api.IDocumentsApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DocumentsApiDesktop constructor(
    private val remoteModule: RemoteModuleDesktop
) : IDocumentsApi {

    override suspend fun updateDocument(
        databaseType: BackendDatabaseType,
        collectionId: String,
        docId: String,
        data: Map<String, Any>
    ): Map<String, Any> {
        return remoteModule.execute {
            requestJson(
                method = "PATCH",
                path = rowsPath(databaseType, collectionId, docId),
                body = mapOf("data" to data)
            )
        }
    }

    override suspend fun getDocument(
        databaseType: BackendDatabaseType,
        collectionId: String,
        documentId: String,
    ): Map<String, Any> {
        return remoteModule.execute {
            requestJson(
                method = "GET",
                path = rowsPath(databaseType, collectionId, documentId)
            )
        }
    }

    override suspend fun listDocuments(
        databaseType: BackendDatabaseType,
        collectionId: String,
        queries: List<BackendQuery>,
        pageSize: Int,
        onNewValues: (List<Map<String, Any>>) -> Boolean,
    ) {
        remoteModule.execute {
            var cursor: String = ""
            do {
                val params = buildList {
                    addAll(buildQuery(queries).map { "queries[]" to it.toString() })
                    add("queries[]" to queryJson("limit", null, listOf(pageSize)))
                    if (cursor.isNotBlank()) add("queries[]" to queryJson("cursorAfter", null, listOf(cursor)))
                }
                val response = requestJson(
                    method = "GET",
                    path = rowsPath(databaseType, collectionId),
                    query = params
                )
                val rows = (response["rows"] as? List<*>)?.mapNotNull { it as? Map<String, Any> } ?: emptyList()

                val shouldLoadMore = onNewValues(rows)
                if (shouldLoadMore && rows.size >= pageSize) {
                    cursor = rows.lastOrNull()?.get("\$id") as? String ?: ""
                } else {
                    cursor = ""
                }
            } while (cursor.isNotBlank())
        }
    }

    override suspend fun deleteDocument(
        databaseType: BackendDatabaseType,
        collectionId: String,
        documentId: String,
    ) {
        remoteModule.execute {
            requestJson(
                method = "DELETE",
                path = rowsPath(databaseType, collectionId, documentId)
            )
        }
    }

    private fun rowsPath(
        databaseType: BackendDatabaseType,
        collectionId: String,
        docId: String? = null
    ): String = buildString {
        append("/tablesdb/")
        append(databaseType.id)
        append("/tables/")
        append(collectionId)
        append("/rows")
        if (!docId.isNullOrBlank()) {
            append("/")
            append(docId)
        }
    }

    private fun buildQuery(queries: List<BackendQuery>): List<JsonObject> {
        return queries.map { query ->
            when (query) {
                is BackendQuery.OR -> queryObject("or", null, JsonArray(buildQuery(query.queries)))
                is BackendQuery.Equals -> queryObject("equal", query.key, JsonArray(listOf(query.value.toJsonElement())))
                is BackendQuery.IsNull -> queryObject("isNull", query.key, null)
                is BackendQuery.GreaterThan -> queryObject("greaterThan", query.key, JsonArray(listOf(query.value.toJsonElement())))
                is BackendQuery.UpdatedAfter -> queryObject("greaterThan", "\$updatedAt", JsonArray(listOf(query.value.toJsonElement())))
            }
        }
    }

    private fun queryJson(method: String, attribute: String?, values: List<Any?>?): String =
        queryObject(method, attribute, values?.let { JsonArray(it.map { v -> v.toJsonElement() }) }).toString()

    private fun queryObject(method: String, attribute: String?, values: JsonArray?): JsonObject {
        return buildJsonObject {
            put("method", method)
            if (attribute != null) put("attribute", attribute)
            if (values != null) put("values", values)
        }
    }
}
