package feature_test

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"regexp"
	"strings"
	"testing"
)

func TestProfilePhotoEncryptedStorageAndPrefs(t *testing.T) {
	e := newTestEnv(t)
	blob := []byte{0x00, 0xde, 0xad, 0xbe, 0xef, '{', '"', 'x', '"', '}'}
	encoded := base64.StdEncoding.EncodeToString(blob)

	code, out := e.do(e.owner, "PATCH", "/v1/account/prefs", map[string]any{
		"prefs": map[string]any{
			"userImage":      "fileWithKey:{\"v\":1,\"key\":\"k\"}",
			"userName":       "encrypted-name",
			"userKeyVersion": 1,
			"imageData":      encoded,
		},
	})
	if code != 200 {
		t.Fatalf("prefs upload: code=%d out=%v", code, out)
	}
	var prefsRaw string
	if err := e.svc.DB.QueryRow(`SELECT prefs FROM users WHERE "$id" = ?`, e.ownerID).Scan(&prefsRaw); err != nil {
		t.Fatalf("read prefs: %v", err)
	}
	var prefs map[string]any
	if err := json.Unmarshal([]byte(prefsRaw), &prefs); err != nil {
		t.Fatalf("parse prefs: %v", err)
	}
	if _, leaked := prefs["imageData"]; leaked {
		t.Fatalf("imageData persisted in prefs: %v", prefs)
	}
	imagePath, _ := prefs["imagePath"].(string)
	if !regexp.MustCompile(`^profiles/[A-Za-z0-9._-]+$`).MatchString(imagePath) {
		t.Fatalf("imagePath = %q", imagePath)
	}
	fileID := strings.TrimPrefix(imagePath, "profiles/")

	// owner downloads exact ciphertext bytes; another user cannot.
	resp, got := storageRaw(t, e.owner, "GET", e.base+"/v1/storage/buckets/profiles/files/"+fileID+"/download", nil, "")
	if resp.StatusCode != 200 || !bytes.Equal(got, blob) {
		t.Fatalf("profile download: %d len=%d want %d", resp.StatusCode, len(got), len(blob))
	}
	if resp, _ := storageRaw(t, e.member, "GET", e.base+"/v1/storage/buckets/profiles/files/"+fileID+"/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("other user read profile photo: %d want 404", resp.StatusCode)
	}

	// GET /account exposes the stored imagePath.
	code, account := e.do(e.owner, "GET", "/v1/account", nil)
	if code != 200 {
		t.Fatalf("GET account: %d %v", code, account)
	}
	data, _ := account["data"].(map[string]any)
	if data == nil {
		data = account
	}
	if prefsMap, _ := data["prefs"].(map[string]any); prefsMap != nil {
		if prefsMap["imagePath"] != imagePath {
			t.Fatalf("account prefs imagePath=%v want %q", prefsMap["imagePath"], imagePath)
		}
	} else {
		t.Fatalf("account response missing prefs: %v", account)
	}

	// Invalid base64 is rejected and does not touch stored path.
	code, _ = e.do(e.owner, "PATCH", "/v1/account/prefs", map[string]any{
		"prefs": map[string]any{"imageData": "not-base64!!!"},
	})
	if code != 400 {
		t.Fatalf("invalid imageData code=%d want 400", code)
	}

	// Empty imagePath clears the reference.
	code, _ = e.do(e.owner, "PATCH", "/v1/account/prefs", map[string]any{
		"prefs": map[string]any{"imagePath": ""},
	})
	if code != 200 {
		t.Fatalf("clear imagePath code=%d", code)
	}
	if err := e.svc.DB.QueryRow(`SELECT prefs FROM users WHERE "$id" = ?`, e.ownerID).Scan(&prefsRaw); err != nil {
		t.Fatalf("read prefs: %v", err)
	}
	prefs = nil
	_ = json.Unmarshal([]byte(prefsRaw), &prefs)
	if _, exists := prefs["imagePath"]; exists {
		t.Fatalf("imagePath not cleared: %v", prefs)
	}
}

func TestGroupAndMemberImageUpdatesAuthz(t *testing.T) {
	e := newTestEnv(t)
	blob1 := []byte("encrypted-group-photo-1")
	blob2 := []byte("encrypted-group-photo-2")

	code, out := e.do(e.owner, "PATCH", "/v1/groups", map[string]any{
		"groupId":        e.groupID,
		"groupData":      "group-data-1",
		"groupImageData": base64.StdEncoding.EncodeToString(blob1),
	})
	if code != 200 {
		t.Fatalf("group update: code=%d out=%v", code, out)
	}
	path1, _ := out["imagePath"].(string)
	if !strings.HasPrefix(path1, "groups/") {
		t.Fatalf("group imagePath=%q", path1)
	}
	id1 := strings.TrimPrefix(path1, "groups/")
	resp, got := storageRaw(t, e.member, "GET", e.base+"/v1/storage/buckets/groups/files/"+id1+"/download", nil, "")
	if resp.StatusCode != 200 || !bytes.Equal(got, blob1) {
		t.Fatalf("member group image download: %d", resp.StatusCode)
	}
	if resp, _ := storageRaw(t, e.other, "GET", e.base+"/v1/storage/buckets/groups/files/"+id1+"/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("outsider group image download: %d want 404", resp.StatusCode)
	}

	// replacing the photo creates a new blob/path; old path keep is supported
	code, out = e.do(e.owner, "PATCH", "/v1/groups", map[string]any{
		"groupId":        e.groupID,
		"groupData":      "group-data-2",
		"groupImageData": base64.StdEncoding.EncodeToString(blob2),
	})
	if code != 200 {
		t.Fatalf("group image replace: code=%d out=%v", code, out)
	}
	path2, _ := out["imagePath"].(string)
	if path2 == "" || path2 == path1 {
		t.Fatalf("group imagePath not replaced: %q -> %q", path1, path2)
	}
	id2 := strings.TrimPrefix(path2, "groups/")
	if resp, got := storageRaw(t, e.owner, "GET", e.base+"/v1/storage/buckets/groups/files/"+id2+"/download", nil, ""); resp.StatusCode != 200 || !bytes.Equal(got, blob2) {
		t.Fatalf("replaced group image download: %d", resp.StatusCode)
	}
	if resp, _ := storageRaw(t, e.owner, "GET", e.base+"/v1/storage/buckets/groups/files/"+id1+"/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("replaced group image blob still downloadable: %d want 404", resp.StatusCode)
	}
	// no new imageData -> existing path kept/cleared from payload; clearing works
	code, out = e.do(e.owner, "PATCH", "/v1/groups", map[string]any{
		"groupId":   e.groupID,
		"groupData": "group-data-3",
		"imagePath": "",
	})
	if code != 200 || out["imagePath"] != nil {
		t.Fatalf("group image clear: code=%d out=%v", code, out)
	}
	// non-owner cannot update group or its image
	if code, _ := e.do(e.member, "PATCH", "/v1/groups", map[string]any{
		"groupId": e.groupID, "groupData": "hack",
		"groupImageData": base64.StdEncoding.EncodeToString(blob1),
	}); code != 403 {
		t.Fatalf("member group image update: code=%d want 403", code)
	}

	// batch member profile update (photo propagation) stores encrypted blob in group scope
	memberBlob := []byte("encrypted-member-photo")
	code, out = e.do(e.owner, "PATCH", "/v1/members", map[string]any{
		"data": []any{
			map[string]any{
				"memberId":        "mem-owner",
				"groupKeyVersion": 1,
				"memberData":      "member-data",
				"memberImageData": base64.StdEncoding.EncodeToString(memberBlob),
			},
		},
	})
	if code != 200 {
		t.Fatalf("member image update: code=%d out=%v", code, out)
	}
	var memberPrefs string
	if err := e.svc.DB.QueryRow(`SELECT resourceData FROM group_members WHERE "$id" = 'mem-owner'`).Scan(&memberPrefs); err != nil {
		t.Fatalf("read member: %v", err)
	}
	var memberImagePath string
	if err := e.svc.DB.QueryRow(`SELECT imagePath FROM group_members WHERE "$id" = 'mem-owner'`).Scan(&memberImagePath); err != nil || memberImagePath == "" {
		t.Fatalf("member imagePath missing: %q err=%v", memberImagePath, err)
	}
	if !strings.HasPrefix(memberImagePath, "groups/") {
		t.Fatalf("member imagePath=%q", memberImagePath)
	}
	mid := strings.TrimPrefix(memberImagePath, "groups/")
	if resp, got := storageRaw(t, e.member, "GET", e.base+"/v1/storage/buckets/groups/files/"+mid+"/download", nil, ""); resp.StatusCode != 200 || !bytes.Equal(got, memberBlob) {
		t.Fatalf("member group photo download: %d", resp.StatusCode)
	}
	if resp, _ := storageRaw(t, e.other, "GET", e.base+"/v1/storage/buckets/groups/files/"+mid+"/download", nil, ""); resp.StatusCode != 404 {
		t.Fatalf("outsider member photo download: %d want 404", resp.StatusCode)
	}
	// outsider cannot update the member row with an image
	if code, _ := e.do(e.other, "PATCH", "/v1/members", map[string]any{
		"data": []any{
			map[string]any{
				"memberId":        "mem-owner",
				"groupKeyVersion": 1,
				"memberData":      "hack",
				"memberImageData": base64.StdEncoding.EncodeToString(blob1),
			},
		},
	}); code != 200 {
		t.Fatalf("batch member update returns updated count: code=%d", code)
	}
	// outsider did not alter the stored payload/path
	var afterData, afterPath string
	_ = e.svc.DB.QueryRow(`SELECT resourceData, imagePath FROM group_members WHERE "$id" = 'mem-owner'`).Scan(&afterData, &afterPath)
	if afterData != "member-data" || afterPath != memberImagePath {
		t.Fatalf("outsider modified member row: data=%q path=%q", afterData, afterPath)
	}
	_ = http.StatusOK
}

func TestGroupCreateStoresEncryptedGroupAndMemberImages(t *testing.T) {
	e := newTestEnv(t)
	groupBlob := []byte("encrypted-created-group-image")
	memberBlob := []byte("encrypted-created-member-image")
	code, out := e.do(e.owner, "POST", "/v1/groups", map[string]any{
		"encryptedGroupKey": "k", "signedPublicKey": "k", "ownerIdentityKey": "k",
		"groupMemberIntegrity": "k", "serverIntegrity": "k", "encryptedUserKeys": "k",
		"keyId": "k", "memberVerification": "k", "groupData": "k", "memberData": "k",
		"userKeyVersion":  1,
		"groupImageData":  base64.StdEncoding.EncodeToString(groupBlob),
		"memberImageData": base64.StdEncoding.EncodeToString(memberBlob),
	})
	if code != 200 {
		t.Fatalf("create group with images: code=%d out=%v", code, out)
	}
	groupID, _ := out["groupId"].(string)
	if groupID == "" {
		t.Fatalf("missing groupId: %v", out)
	}
	var groupImagePath, memberImagePath string
	if err := e.svc.DB.QueryRow(`SELECT imagePath FROM groups WHERE "$id" = ?`, groupID).Scan(&groupImagePath); err != nil || groupImagePath == "" {
		t.Fatalf("group imagePath missing: %q err=%v", groupImagePath, err)
	}
	if err := e.svc.DB.QueryRow(`SELECT imagePath FROM group_members WHERE groupId = ? AND ownerUserId = ?`, groupID, e.ownerID).Scan(&memberImagePath); err != nil || memberImagePath == "" {
		t.Fatalf("member imagePath missing: %q err=%v", memberImagePath, err)
	}
	owner := &http.Client{Jar: e.owner.Jar}
	resp, _ := storageRaw(t, owner, "GET", e.base+"/v1/storage/buckets/groups/files/"+strings.TrimPrefix(groupImagePath, "groups/")+"/download", nil, "")
	if resp.StatusCode != 200 {
		t.Fatalf("created group image not downloadable: %d", resp.StatusCode)
	}
	resp, got := storageRaw(t, owner, "GET", e.base+"/v1/storage/buckets/groups/files/"+strings.TrimPrefix(memberImagePath, "groups/")+"/download", nil, "")
	if resp.StatusCode != 200 || !bytes.Equal(got, memberBlob) {
		t.Fatalf("created member image download: %d", resp.StatusCode)
	}
}
