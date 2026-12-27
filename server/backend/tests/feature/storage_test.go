package feature_test

import (
	"bytes"
	"io"
	"mime/multipart"
	"net/http"
	"testing"
)

func storageRaw(t *testing.T, c *http.Client, method, url string, body []byte, contentType string) (*http.Response, []byte) {
	t.Helper()
	req, err := http.NewRequest(method, url, bytes.NewReader(body))
	if err != nil {
		t.Fatal(err)
	}
	if contentType != "" {
		req.Header.Set("Content-Type", contentType)
	}
	resp, err := c.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(resp.Body)
	return resp, out
}

func TestEncryptedStorageProfileAndGroupAccess(t *testing.T) {
	e := newTestEnv(t)
	blob := []byte{0x00, 0xff, '{', '"', 'd', 'a', 't', 'a', '"', ':', '"', 'x', '"', '}'} // looks like JSON on purpose

	// profile bucket: owner uploads (raw PUT), owner downloads exact bytes
	resp, out := storageRaw(t, e.owner, "PUT", e.base+"/v1/storage/buckets/profiles/files/avatar1", blob, "application/octet-stream")
	if resp.StatusCode != 200 {
		t.Fatalf("upload profile: %d %s", resp.StatusCode, out)
	}
	resp, got := storageRaw(t, e.owner, "GET", e.base+"/v1/storage/buckets/profiles/files/avatar1/download", nil, "")
	if resp.StatusCode != 200 || !bytes.Equal(got, blob) {
		t.Fatalf("download profile: %d len=%d want %d", resp.StatusCode, len(got), len(blob))
	}
	// another user cannot read or delete it
	if resp, _ := storageRaw(t, e.member, "GET", e.base+"/v1/storage/buckets/profiles/files/avatar1/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("member read profile: %d want 404", resp.StatusCode)
	}
	if resp, _ := storageRaw(t, e.member, "DELETE", e.base+"/v1/storage/buckets/profiles/files/avatar1", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("member delete profile: %d want 404", resp.StatusCode)
	}
	// metadata JSON (bare, unwrapped for /v1)
	code, meta := e.do(e.owner, "GET", "/v1/storage/buckets/profiles/files/avatar1", nil)
	if code != 200 || meta["fileId"] == nil && meta["$id"] == nil {
		t.Fatalf("metadata: %d %v", code, meta)
	}
	// owner deletes
	if resp, _ := storageRaw(t, e.owner, "DELETE", e.base+"/v1/storage/buckets/profiles/files/avatar1", nil, ""); resp.StatusCode != 200 {
		t.Fatalf("owner delete: %d", resp.StatusCode)
	}
	if resp, _ := storageRaw(t, e.owner, "GET", e.base+"/v1/storage/buckets/profiles/files/avatar1/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("download deleted: %d want 404", resp.StatusCode)
	}

	// group bucket: uploader must be member; group members can download; outsider cannot
	url := e.base + "/v1/storage/buckets/groups/files/gimg1?groupId=" + e.groupID
	if resp, out := storageRaw(t, e.other, "PUT", url, blob, "image/jpeg"); resp.StatusCode != 403 {
		t.Fatalf("outsider group upload: %d %s", resp.StatusCode, out)
	}
	if resp, out := storageRaw(t, e.owner, "PUT", url, blob, "image/jpeg"); resp.StatusCode != 200 {
		t.Fatalf("owner group upload: %d %s", resp.StatusCode, out)
	}
	if resp, got := storageRaw(t, e.member, "GET", e.base+"/v1/storage/buckets/groups/files/gimg1/download", nil, ""); resp.StatusCode != 200 || !bytes.Equal(got, blob) {
		t.Fatalf("member group download: %d", resp.StatusCode)
	}
	if resp, _ := storageRaw(t, e.other, "GET", e.base+"/v1/storage/buckets/groups/files/gimg1/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("outsider group download: %d want 404", resp.StatusCode)
	}
	// unauth rejected
	if resp, _ := storageRaw(t, &http.Client{}, "GET", e.base+"/v1/storage/buckets/groups/files/gimg1/download", nil, ""); resp.StatusCode != 401 {
		t.Fatalf("anonymous download: %d want 401", resp.StatusCode)
	}

	// Appwrite-style multipart upload: POST /files with file + fileId + groupId
	var body bytes.Buffer
	mw := multipart.NewWriter(&body)
	_ = mw.WriteField("fileId", "gimg2")
	_ = mw.WriteField("groupId", e.groupID)
	fw, _ := mw.CreateFormFile("file", "blob.bin")
	_, _ = fw.Write(blob)
	_ = mw.Close()
	req, _ := http.NewRequest("POST", e.base+"/v1/storage/buckets/groups/files", &body)
	req.Header.Set("Content-Type", mw.FormDataContentType())
	resp, err := e.owner.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("multipart upload: %d", resp.StatusCode)
	}
	if resp, got := storageRaw(t, e.member, "GET", e.base+"/v1/storage/buckets/groups/files/gimg2/download", nil, ""); resp.StatusCode != 200 || !bytes.Equal(got, blob) {
		t.Fatalf("multipart download: %d", resp.StatusCode)
	}
}
