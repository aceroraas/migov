package main

import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"testing"
	"time"
)

type testDevice struct {
	deviceID       string
	sigPub         string
	encPub         string
	token          string
	privateKeySeed []byte
}

func makeDevice(t *testing.T, srv *httptest.Server, country string) testDevice {
	t.Helper()
	seed := make([]byte, 32)
	_, _ = rand.Read(seed)
	priv := ed25519.NewKeyFromSeed(seed)
	pub := priv.Public().(ed25519.PublicKey)
	sum := sha256.Sum256(pub)
	id := hex.EncodeToString(sum[:])[:32]
	sigPub := base64.StdEncoding.EncodeToString(pub)

	encRaw := make([]byte, 32)
	_, _ = rand.Read(encRaw)
	encPub := base64.StdEncoding.EncodeToString(encRaw)

	msg := registerSigningString(id, country, sigPub, encPub)
	sig := base64.StdEncoding.EncodeToString(ed25519.Sign(priv, []byte(msg)))
	body, _ := json.Marshal(map[string]string{
		"deviceId": id, "countryId": country, "sigPubKey": sigPub, "encPubKey": encPub, "signature": sig,
	})
	resp, err := http.Post(srv.URL+"/v1/devices/register", "application/json", bytes.NewReader(body))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("register status %d", resp.StatusCode)
	}
	var out struct {
		DeviceToken string `json:"deviceToken"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&out)
	return testDevice{deviceID: id, sigPub: sigPub, encPub: encPub, token: out.DeviceToken, privateKeySeed: seed}
}

func doReq(t *testing.T, method, url, token string, body any) (*http.Response, map[string]any) {
	t.Helper()
	var rdr *bytes.Reader
	if body != nil {
		raw, _ := json.Marshal(body)
		rdr = bytes.NewReader(raw)
	} else {
		rdr = bytes.NewReader(nil)
	}
	req, _ := http.NewRequest(method, url, rdr)
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var out map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&out)
	return resp, out
}

func hashesFor(payloads map[string]string) map[string]string {
	out := make(map[string]string, len(payloads))
	for k, v := range payloads {
		raw, _ := base64.StdEncoding.DecodeString(v)
		sum := sha256.Sum256(raw)
		out[k] = hex.EncodeToString(sum[:])
	}
	return out
}

func TestRelayFlow(t *testing.T) {
	dir := t.TempDir()
	store, err := OpenStore(filepath.Join(dir, "relay.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer store.Close()
	cfg := loadConfig()
	srv := NewServer(cfg, store, "test")
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	a := makeDevice(t, ts, "MIG-TEST")
	b := makeDevice(t, ts, "MIG-TEST")

	// Build and sign an event from A to B and A.
	payloads := map[string]string{
		a.deviceID: base64.StdEncoding.EncodeToString([]byte("hello-a")),
		b.deviceID: base64.StdEncoding.EncodeToString([]byte("hello-b")),
	}
	ev := Envelope{
		EventID:        "evt-00000001",
		CountryID:      "MIG-TEST",
		SenderDeviceID: a.deviceID,
		SenderPubKey:   a.sigPub,
		CreatedAt:      time.Now().UnixMilli(),
		Seq:            1,
		Type:           "test.ping",
		Recipients:     []string{a.deviceID, b.deviceID},
		Payloads:       payloads,
		PayloadHashes:  hashesFor(payloads),
	}
	priv := ed25519.NewKeyFromSeed(a.privateKeySeed)
	ev.Signature = base64.StdEncoding.EncodeToString(ed25519.Sign(priv, []byte(envelopeSigningString(&ev))))

	resp, out := doReq(t, "POST", ts.URL+"/v1/events", a.token, ev)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("put event status %d: %v", resp.StatusCode, out)
	}
	if out["serverSeq"].(float64) < 1 {
		t.Fatalf("bad seq: %v", out)
	}

	// Idempotent retry.
	resp, out = doReq(t, "POST", ts.URL+"/v1/events", a.token, ev)
	if resp.StatusCode != http.StatusOK || out["duplicate"] != true {
		t.Fatalf("expected duplicate, got %d %v", resp.StatusCode, out)
	}

	// B sees only its own ciphertext.
	resp, out = doReq(t, "GET", ts.URL+"/v1/inbox", b.token, nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("inbox status %d", resp.StatusCode)
	}
	events := out["events"].([]any)
	if len(events) != 1 {
		t.Fatalf("expected 1 event, got %d", len(events))
	}
	got := events[0].(map[string]any)
	gotPayloads := got["payloads"].(map[string]any)
	if len(gotPayloads) != 1 || gotPayloads[b.deviceID] == nil {
		t.Fatalf("inbox leaked payloads: %v", gotPayloads)
	}
	// The trimmed envelope must still carry all signed hashes and verify.
	rawGot, _ := json.Marshal(got)
	var inboxEnv Envelope
	if err := json.Unmarshal(rawGot, &inboxEnv); err != nil {
		t.Fatal(err)
	}
	if len(inboxEnv.PayloadHashes) != 2 {
		t.Fatalf("inbox dropped payload hashes: %v", inboxEnv.PayloadHashes)
	}
	if err := verifyEd25519(inboxEnv.SenderPubKey, inboxEnv.Signature, envelopeSigningString(&inboxEnv)); err != nil {
		t.Fatalf("trimmed envelope signature no longer verifies: %v", err)
	}

	// Ack removes it; B no longer sees it.
	resp, out = doReq(t, "POST", ts.URL+"/v1/acks", b.token, map[string]any{"eventIds": []string{ev.EventID}})
	if resp.StatusCode != http.StatusOK || out["acked"].(float64) != 1 {
		t.Fatalf("ack failed: %d %v", resp.StatusCode, out)
	}
	_, out = doReq(t, "GET", ts.URL+"/v1/inbox", b.token, nil)
	if len(out["events"].([]any)) != 0 {
		t.Fatalf("expected empty inbox after ack")
	}

	// A still has its copy; after acking, the event is gone and duplicate stays idempotent.
	_, out = doReq(t, "GET", ts.URL+"/v1/inbox", a.token, nil)
	if len(out["events"].([]any)) != 1 {
		t.Fatalf("expected A copy")
	}
	_, _ = doReq(t, "POST", ts.URL+"/v1/acks", a.token, map[string]any{"eventIds": []string{ev.EventID}})
	resp, out = doReq(t, "POST", ts.URL+"/v1/events", a.token, ev)
	if resp.StatusCode != http.StatusOK || out["duplicate"] != true {
		t.Fatalf("expected tombstone duplicate, got %d %v", resp.StatusCode, out)
	}
}

func TestRejectsBadSignature(t *testing.T) {
	store, _ := OpenStore(":memory:")
	defer store.Close()
	srv := NewServer(loadConfig(), store, "test")
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	a := makeDevice(t, ts, "MIG-BAD")
	badPayloads := map[string]string{a.deviceID: base64.StdEncoding.EncodeToString([]byte("x"))}
	ev := Envelope{
		EventID:        "evt-bad-0001",
		CountryID:      "MIG-BAD",
		SenderDeviceID: a.deviceID,
		SenderPubKey:   a.sigPub,
		CreatedAt:      time.Now().UnixMilli(),
		Seq:            1,
		Type:           "test.ping",
		Recipients:     []string{a.deviceID},
		Payloads:       badPayloads,
		PayloadHashes:  hashesFor(badPayloads),
		Signature:      base64.StdEncoding.EncodeToString(make([]byte, 64)),
	}
	resp, _ := doReq(t, "POST", ts.URL+"/v1/events", a.token, ev)
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", resp.StatusCode)
	}
}

func TestCountryDeletePurgesEverythingAndKeepsOnlyMarker(t *testing.T) {
	store, err := OpenStore(":memory:")
	if err != nil {
		t.Fatal(err)
	}
	defer store.Close()
	srv := NewServer(loadConfig(), store, "test")
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	a := makeDevice(t, ts, "MIG-DEL")
	b := makeDevice(t, ts, "MIG-DEL")
	payloads := map[string]string{
		a.deviceID: base64.StdEncoding.EncodeToString([]byte("a")),
		b.deviceID: base64.StdEncoding.EncodeToString([]byte("b")),
	}
	ev := Envelope{
		EventID: "evt-del-0001", CountryID: "MIG-DEL",
		SenderDeviceID: a.deviceID, SenderPubKey: a.sigPub,
		CreatedAt: time.Now().UnixMilli(), Seq: 1, Type: "test.ping",
		Recipients: []string{a.deviceID, b.deviceID}, Payloads: payloads, PayloadHashes: hashesFor(payloads),
	}
	priv := ed25519.NewKeyFromSeed(a.privateKeySeed)
	ev.Signature = base64.StdEncoding.EncodeToString(ed25519.Sign(priv, []byte(envelopeSigningString(&ev))))
	resp, _ := doReq(t, "POST", ts.URL+"/v1/events", a.token, ev)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("put event: %d", resp.StatusCode)
	}

	now := time.Now().UnixMilli()
	// Wrong signature must not purge anything.
	bad := base64.StdEncoding.EncodeToString(make([]byte, 64))
	resp, _ = doReq(t, "POST", ts.URL+"/v1/country/delete", a.token, map[string]any{"requestedAt": now, "signature": bad})
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("bad delete signature: expected 400 got %d", resp.StatusCode)
	}
	// Stale timestamp rejected.
	stale := base64.StdEncoding.EncodeToString(ed25519.Sign(priv, []byte(countryDeleteSigningString("MIG-DEL", a.deviceID, now-10*60*1000))))
	resp, _ = doReq(t, "POST", ts.URL+"/v1/country/delete", a.token, map[string]any{"requestedAt": now - 10*60*1000, "signature": stale})
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("stale delete: expected 400 got %d", resp.StatusCode)
	}

	sig := base64.StdEncoding.EncodeToString(ed25519.Sign(priv, []byte(countryDeleteSigningString("MIG-DEL", a.deviceID, now))))
	resp, out := doReq(t, "POST", ts.URL+"/v1/country/delete", a.token, map[string]any{"requestedAt": now, "signature": sig})
	if resp.StatusCode != http.StatusOK || out["deleted"] != true {
		t.Fatalf("delete country failed: %d %v", resp.StatusCode, out)
	}
	// Old tokens no longer work.
	resp, _ = doReq(t, "GET", ts.URL+"/v1/inbox", b.token, nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("old token after delete: expected 401 got %d", resp.StatusCode)
	}
	// No devices, events, deliveries or tombstones remain; only the tiny marker.
	for _, table := range []string{"devices", "events", "deliveries", "tombstones"} {
		var n int
		if err := store.db.QueryRow("SELECT COUNT(*) FROM " + table).Scan(&n); err != nil {
			t.Fatal(err)
		}
		if n != 0 {
			t.Fatalf("table %s not purged: %d rows", table, n)
		}
	}
	var markers int
	if err := store.db.QueryRow(`SELECT COUNT(*) FROM deleted_countries WHERE country_id='MIG-DEL'`).Scan(&markers); err != nil || markers != 1 {
		t.Fatalf("expected one deletion marker, got %d err=%v", markers, err)
	}
	// Re-registering the deleted country is rejected with 410 and the marker remains.
	_, regErr := store.Register(Device{ID: "dev-new-000000000001", CountryID: "MIG-DEL"}, 10)
	if !errors.Is(regErr, ErrCountryDeleted) {
		t.Fatalf("expected ErrCountryDeleted, got %v", regErr)
	}
}
