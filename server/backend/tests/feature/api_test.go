package feature_test

import (
	"testing"

	"app/tests"
)

func TestHealthReportsOK(t *testing.T) {
	client := tests.New(t)

	client.GetJSON("/health").AssertOK().AssertJSON(map[string]any{"status": "ok"})
}

// The clients prefix every call with /v1 and expect the bare (unwrapped)
// shape; /v1/config must not carry the {"data": ...} envelope.
func TestV1ConfigIsBare(t *testing.T) {
	client := tests.New(t)

	client.GetJSON("/v1/config").AssertOK().AssertJSON(map[string]any{"projectId": "standalone"})
}

func TestAccountRequiresAuth(t *testing.T) {
	client := tests.New(t)

	client.GetJSON("/v1/account").AssertUnauthorized()
}
