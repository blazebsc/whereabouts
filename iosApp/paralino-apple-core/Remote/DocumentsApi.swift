//
//  DocumentsApi.swift
//  paralino-ios
//

import Foundation
import shared

class DocumentsApi: IDocumentApiIOS {

    let remoteModule: RemoteModule

    init(remoteModule: RemoteModule) {
        self.remoteModule = remoteModule
    }

    func deleteDocument(databaseType: BackendDatabaseType, collectionId: String, documentId: String) async throws -> Payload<KotlinUnit> {
        await remoteModule.execute { module in
            _ = try await module.requestJson(
                method: "DELETE",
                path: self.rowsPath(databaseType: databaseType, collectionId: collectionId, docId: documentId)
            )
            return KotlinUnit()
        }
    }

    func getDocument(databaseType: BackendDatabaseType, collectionId: String, documentId: String) async throws -> Payload<NSDictionary> {
        return await remoteModule.execute { module in
            let result = try await module.requestJson(
                method: "GET",
                path: self.rowsPath(databaseType: databaseType, collectionId: collectionId, docId: documentId)
            )
            return NSDictionary(dictionary: result)
        }
    }

    func listDocuments(
        databaseType: BackendDatabaseType,
        collectionId: String,
        queries: [any BackendQuery],
        pageSize: Int32,
        onNewValues: @escaping ([[String : Any]]) -> KotlinBoolean
    ) async throws -> Payload<KotlinUnit> {
        await remoteModule.execute { module in
            var cursor: String = ""
            repeat {
                var params: [(String, String)] = []
                params.append(contentsOf: self.buildQueries(queries: queries).map { ("queries[]", $0) })
                params.append(("queries[]", self.queryJson(method: "limit", attribute: nil, values: [Int(pageSize)])))
                if !cursor.isEmpty {
                    params.append(("queries[]", self.queryJson(method: "cursorAfter", attribute: nil, values: [cursor])))
                }

                let response = try await module.requestJson(
                    method: "GET",
                    path: self.rowsPath(databaseType: databaseType, collectionId: collectionId),
                    query: params
                )
                let rows = (response["rows"] as? [[String: Any]]) ?? []

                let shouldLoadMore = onNewValues(rows) == true
                if shouldLoadMore && rows.count >= Int(pageSize) {
                    cursor = rows.last?["$id"] as? String ?? ""
                } else {
                    cursor = ""
                }
            } while !cursor.isEmpty
            return KotlinUnit()
        }
    }

    func updateDocument(databaseType: BackendDatabaseType, collectionId: String, docId: String, data: [String: Any]) async throws -> Payload<NSDictionary> {
        // Data comes from Kotlin and is not mutated after this call.
        nonisolated(unsafe) let rowData = data
        return await remoteModule.execute { module in
            let result = try await module.requestJson(
                method: "PATCH",
                path: self.rowsPath(databaseType: databaseType, collectionId: collectionId, docId: docId),
                body: ["data": rowData]
            )
            return NSDictionary(dictionary: result)
        }
    }

    private func rowsPath(databaseType: BackendDatabaseType, collectionId: String, docId: String? = nil) -> String {
        var path = "/tablesdb/\(databaseType.id)/tables/\(collectionId)/rows"
        if let docId, !docId.isEmpty {
            path += "/\(docId)"
        }
        return path
    }

    private func buildQueries(queries: [any BackendQuery]) -> [String] {
        buildQueryObjects(queries: queries).map { queryJson(object: $0) }
    }

    private func buildQueryObjects(queries: [any BackendQuery]) -> [[String: Any]] {
        queries.map { element in
            if let element = element as? shared.BackendQueryOR {
                // Parity with Android: OR values are nested query objects,
                // not JSON strings.
                return queryObject(method: "or", attribute: nil, values: buildQueryObjects(queries: element.queries))
            } else if let element = element as? shared.BackendQueryEquals {
                return queryObject(method: "equal", attribute: element.key, values: [element.value as Any])
            } else if let element = element as? shared.BackendQueryIsNull {
                return queryObject(method: "isNull", attribute: element.key, values: nil)
            } else if let element = element as? shared.BackendQueryGreaterThan {
                return queryObject(method: "greaterThan", attribute: element.key, values: [element.value as Any])
            } else if let element = element as? shared.BackendQueryUpdatedAfter {
                return queryObject(method: "greaterThan", attribute: "$updatedAt", values: [element.value])
            }
            return queryObject(method: "isNull", attribute: nil, values: nil)
        }
    }

    private func queryObject(method: String, attribute: String?, values: [Any]?) -> [String: Any] {
        var object: [String: Any] = ["method": method]
        if let attribute {
            object["attribute"] = attribute
        }
        if let values {
            object["values"] = values
        }
        return object
    }

    private func queryJson(method: String, attribute: String?, values: [Any]?) -> String {
        queryJson(object: queryObject(method: method, attribute: attribute, values: values))
    }

    private func queryJson(object: [String: Any]) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: object) else {
            return "{}"
        }
        return String(data: data, encoding: .utf8) ?? "{}"
    }
}
