package httpapi

import (
	"encoding/base64"
	"errors"
	"io"
	"net/http"
	"regexp"
	"strings"
	"time"

	"app/store"
)

// Encrypted blob storage for client-encrypted images (profile photos, group
// and member avatars). The server never holds keys: bytes are ciphertext and
// are stored verbatim.
//
// Buckets:
//   - "profiles": private to the uploading user (owner-only)
//   - "groups":   shared with a group; upload/download requires membership
//
// Appwrite-compatible download path so the upstream image stack can be
// merged with minimal client changes:
//
//	GET /v1/storage/buckets/{bucketId}/files/{fileId}/download

var storageIDRe = regexp.MustCompile(`^[A-Za-z0-9._-]{1,128}$`)
var validStorageBuckets = map[string]bool{"profiles": true, "groups": true}

const maxStorageFileBytes = 5 << 20

func validStorageID(s string) bool {
	return s != "." && s != ".." && storageIDRe.MatchString(s)
}

// handleStorageUpload accepts raw bytes (PUT /v1/storage/buckets/{b}/files/{f})
// or multipart form data (POST /v1/storage/buckets/{b}/files with "file",
// optional "fileId", "groupId").
func (s *Server) handleStorageUpload(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	bucketID := r.PathValue("bucketId")
	fileID := r.PathValue("fileId")
	groupID := firstNonEmpty(r.URL.Query().Get("groupId"), r.Header.Get("X-Group-Id"))
	mimeType := r.Header.Get("Content-Type")
	var data []byte
	var err error

	if r.Method == http.MethodPost && strings.HasPrefix(mimeType, "multipart/form-data") {
		if err := r.ParseMultipartForm(maxStorageFileBytes + (1 << 20)); err != nil {
			Fail(w, http.StatusBadRequest, "validation_error", "Invalid multipart form")
			return
		}
		if fileID == "" {
			fileID = r.FormValue("fileId")
		}
		if groupID == "" {
			groupID = r.FormValue("groupId")
		}
		file, header, ferr := r.FormFile("file")
		if ferr != nil {
			Fail(w, http.StatusBadRequest, "validation_error", "Missing file part")
			return
		}
		defer file.Close()
		data, err = io.ReadAll(io.LimitReader(file, maxStorageFileBytes+1))
		if header != nil && header.Header.Get("Content-Type") != "" {
			mimeType = header.Header.Get("Content-Type")
		}
	} else {
		data, err = io.ReadAll(io.LimitReader(r.Body, maxStorageFileBytes+1))
	}
	if err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Failed to read upload")
		return
	}
	if len(data) == 0 {
		Fail(w, http.StatusBadRequest, "validation_error", "Empty file")
		return
	}
	if len(data) > maxStorageFileBytes {
		Fail(w, http.StatusRequestEntityTooLarge, "payload_too_large", "File too large")
		return
	}
	if !validStorageBuckets[bucketID] {
		Fail(w, http.StatusBadRequest, "validation_error", "Unknown storage bucket")
		return
	}
	if bucketID == "groups" {
		if groupID == "" || !s.isGroupMember(groupID, user.ID) {
			Fail(w, http.StatusForbidden, "forbidden", "Not a member of this group")
			return
		}
	} else {
		groupID = ""
	}
	if fileID == "" {
		fileID = store.NewID()
	}
	if !validStorageID(fileID) {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid file id")
		return
	}
	if mimeType == "" {
		mimeType = "application/octet-stream"
	}
	if len(mimeType) > 128 {
		mimeType = mimeType[:128]
	}
	now := time.Now().UTC().Format("2006-01-02T15:04:05.000Z")
	_, err = s.DB.Exec(`INSERT INTO "storage_files" ("bucketId", "fileId", "ownerUserId", "groupId", "mimeType", "size", "data", "$createdAt", "$updatedAt")
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT("bucketId", "fileId") DO UPDATE SET
			"groupId"=excluded."groupId", "mimeType"=excluded."mimeType", "size"=excluded."size", "data"=excluded."data", "$updatedAt"=excluded."$updatedAt"
		WHERE "storage_files"."ownerUserId" = excluded."ownerUserId"`,
		bucketID, fileID, user.ID, groupID, mimeType, len(data), data, now, now)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to store file")
		return
	}
	// Did the upsert actually write? A conflicting row owned by someone else
	// is left untouched by the WHERE clause.
	var storedSize int
	if err := s.DB.QueryRow(`SELECT "size" FROM "storage_files" WHERE "bucketId"=? AND "fileId"=? AND "ownerUserId"=?`,
		bucketID, fileID, user.ID).Scan(&storedSize); err != nil {
		Fail(w, http.StatusConflict, "document_already_exists", "File id already in use")
		return
	}
	s.audit("api.storage.upload", bucketID+"/"+fileID, "")
	OK(w, map[string]any{
		"$id": fileID, "bucketId": bucketID, "size": storedSize, "mimeType": mimeType,
		"groupId": groupID, "$createdAt": now, "$updatedAt": now,
	})
}

func (s *Server) authorizeStorageFile(w http.ResponseWriter, r *http.Request, checkMember bool) (bucketID, fileID string, ok bool) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return "", "", false
	}
	bucketID = r.PathValue("bucketId")
	fileID = r.PathValue("fileId")
	if !validStorageBuckets[bucketID] || !validStorageID(fileID) {
		Fail(w, http.StatusNotFound, "file_not_found", "File not found")
		return "", "", false
	}
	var ownerID, groupID string
	err := s.DB.QueryRow(`SELECT "ownerUserId", "groupId" FROM "storage_files" WHERE "bucketId"=? AND "fileId"=?`,
		bucketID, fileID).Scan(&ownerID, &groupID)
	if err != nil {
		Fail(w, http.StatusNotFound, "file_not_found", "File not found")
		return "", "", false
	}
	allowed := ownerID == user.ID
	if !allowed && bucketID == "groups" && groupID != "" && checkMember {
		allowed = s.isGroupMember(groupID, user.ID)
	}
	if !allowed {
		Fail(w, http.StatusNotFound, "file_not_found", "File not found")
		return "", "", false
	}
	return bucketID, fileID, true
}

// handleStorageDownload streams the stored ciphertext bytes.
func (s *Server) handleStorageDownload(w http.ResponseWriter, r *http.Request) {
	bucketID, fileID, ok := s.authorizeStorageFile(w, r, true)
	if !ok {
		return
	}
	var mime string
	var data []byte
	if err := s.DB.QueryRow(`SELECT "mimeType", "data" FROM "storage_files" WHERE "bucketId"=? AND "fileId"=?`,
		bucketID, fileID).Scan(&mime, &data); err != nil {
		Fail(w, http.StatusNotFound, "file_not_found", "File not found")
		return
	}
	w.Header().Set("Content-Type", mime)
	w.Header().Set("Cache-Control", "private, max-age=0")
	w.Header().Set("Content-Length", itoa(len(data)))
	_, _ = w.Write(data)
}

// handleStorageMetadata returns file metadata (no bytes).
func (s *Server) handleStorageMetadata(w http.ResponseWriter, r *http.Request) {
	bucketID, fileID, ok := s.authorizeStorageFile(w, r, true)
	if !ok {
		return
	}
	var groupID, mime, createdAt string
	var size int
	_ = s.DB.QueryRow(`SELECT "groupId", "mimeType", "size", "$createdAt" FROM "storage_files" WHERE "bucketId"=? AND "fileId"=?`,
		bucketID, fileID).Scan(&groupID, &mime, &size, &createdAt)
	OK(w, map[string]any{"$id": fileID, "bucketId": bucketID, "size": size, "mimeType": mime, "groupId": groupID, "$createdAt": createdAt})
}

// handleStorageDelete removes a file (uploader only) and audits it.
func (s *Server) handleStorageDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	bucketID := r.PathValue("bucketId")
	fileID := r.PathValue("fileId")
	if !validStorageBuckets[bucketID] || !validStorageID(fileID) {
		Fail(w, http.StatusNotFound, "file_not_found", "File not found")
		return
	}
	res, err := s.DB.Exec(`DELETE FROM "storage_files" WHERE "bucketId"=? AND "fileId"=? AND "ownerUserId"=?`, bucketID, fileID, user.ID)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to delete file")
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		Fail(w, http.StatusNotFound, "file_not_found", "File not found")
		return
	}
	s.audit("api.storage.delete", bucketID+"/"+fileID, "")
	OK(w, map[string]any{"deleted": true})
}

// decodeImageBase64 accepts standard/URL base64 with or without padding and
// an optional data: URL prefix. The bytes are already client-encrypted.
func decodeImageBase64(encoded string) ([]byte, error) {
	trimmed := strings.TrimSpace(encoded)
	if strings.HasPrefix(trimmed, "data:") {
		if i := strings.Index(trimmed, ","); i > 0 {
			trimmed = trimmed[i+1:]
		}
	}
	if trimmed == "" {
		return nil, errors.New("empty image data")
	}
	for _, enc := range []*base64.Encoding{
		base64.StdEncoding,
		base64.RawStdEncoding,
		base64.URLEncoding,
		base64.RawURLEncoding,
	} {
		if b, err := enc.DecodeString(trimmed); err == nil {
			return b, nil
		}
	}
	return nil, errors.New("invalid base64 image data")
}

// saveImageData stores an uploaded client-encrypted image blob and returns
// the "<bucket>/<fileId>" reference persisted on the owning row.
func (s *Server) saveImageData(w http.ResponseWriter, bucketID, groupID, ownerUserID, encoded string) (string, bool) {
	data, err := decodeImageBase64(encoded)
	if err != nil {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid image data")
		return "", false
	}
	if len(data) == 0 || len(data) > maxStorageFileBytes {
		Fail(w, http.StatusRequestEntityTooLarge, "payload_too_large", "Image too large (max 5 MB)")
		return "", false
	}
	if !validStorageBuckets[bucketID] || (bucketID == "groups" && groupID == "") {
		Fail(w, http.StatusBadRequest, "validation_error", "Invalid image bucket")
		return "", false
	}
	fileID := store.NewID()
	now := time.Now().UTC().Format("2006-01-02T15:04:05.000Z")
	_, err = s.DB.Exec(`INSERT INTO "storage_files" ("bucketId", "fileId", "ownerUserId", "groupId", "mimeType", "size", "data", "$createdAt", "$updatedAt")
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		bucketID, fileID, ownerUserID, groupID, "application/octet-stream", len(data), data, now, now)
	if err != nil {
		Fail(w, http.StatusInternalServerError, "general_error", "Failed to store image")
		return "", false
	}
	s.audit("api.storage.upload", bucketID+"/"+fileID, "")
	return bucketID + "/" + fileID, true
}

// deleteStoragePath removes a replaced blob so old photos do not linger.
// Callers are authorized routes that already verified ownership/membership.
func (s *Server) deleteStoragePath(path, ownerUserID string) {
	parts := strings.SplitN(path, "/", 2)
	if len(parts) != 2 || !validStorageBuckets[parts[0]] || !validStorageID(parts[1]) || ownerUserID == "" {
		return
	}
	// only the uploader's own blob can be replaced here, so a maliciously
	// crafted stored imagePath can never delete another user's/groups's blob
	_, _ = s.DB.Exec(`DELETE FROM "storage_files" WHERE "bucketId"=? AND "fileId"=? AND "ownerUserId"=?`,
		parts[0], parts[1], ownerUserID)
}

func imagePathFromUpdate(updates map[string]any) string {
	if v, ok := updates["imagePath"]; ok {
		p, _ := v.(string)
		return p
	}
	return ""
}
