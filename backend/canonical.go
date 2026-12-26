package main

import (
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"sort"
	"strconv"
	"strings"
)

// Canonical signing strings shared with the Android client.
// Never change these without bumping the protocol version prefix.

func registerSigningString(deviceID, countryID, sigPubKey, encPubKey string) string {
	return strings.Join([]string{
		"migov-register-v1",
		deviceID,
		countryID,
		sigPubKey,
		encPubKey,
	}, "\n")
}

func countryDeleteSigningString(countryID, deviceID string, requestedAt int64) string {
	return strings.Join([]string{
		"migov-country-delete-v1",
		countryID,
		deviceID,
		strconv.FormatInt(requestedAt, 10),
	}, "\n")
}

func envelopeSigningString(env *Envelope) string {
	recipients := append([]string(nil), env.Recipients...)
	sort.Strings(recipients)

	var pb strings.Builder
	for i, r := range recipients {
		if i > 0 {
			pb.WriteByte('\n')
		}
		pb.WriteString(r)
		pb.WriteByte(':')
		pb.WriteString(env.PayloadHashes[r])
	}

	return strings.Join([]string{
		"migov-envelope-v2",
		env.EventID,
		env.CountryID,
		env.SenderDeviceID,
		env.SenderPubKey,
		strconv.FormatInt(env.CreatedAt, 10),
		strconv.FormatInt(env.Seq, 10),
		env.Type,
		strings.Join(recipients, ","),
		pb.String(),
	}, "\n")
}

func decodeB64(s string) ([]byte, error) {
	return base64.StdEncoding.DecodeString(s)
}

func verifyEd25519(pubB64, sigB64, message string) error {
	pub, err := decodeB64(pubB64)
	if err != nil || len(pub) != ed25519.PublicKeySize {
		return errors.New("invalid public key")
	}
	sig, err := decodeB64(sigB64)
	if err != nil || len(sig) != ed25519.SignatureSize {
		return errors.New("invalid signature encoding")
	}
	if !ed25519.Verify(ed25519.PublicKey(pub), []byte(message), sig) {
		return errors.New("invalid signature")
	}
	return nil
}

func deviceIDFromSigKey(pubB64 string) (string, error) {
	pub, err := decodeB64(pubB64)
	if err != nil || len(pub) != ed25519.PublicKeySize {
		return "", errors.New("invalid public key")
	}
	h := sha256.Sum256(pub)
	return hex.EncodeToString(h[:])[:32], nil
}

// DerivedDeviceID is exported for tests and clients tooling.
func DerivedDeviceID(pubB64 string) (string, error) {
	return deviceIDFromSigKey(pubB64)
}

// ValidID restricts identifiers to a safe, canonical charset.
func ValidID(s string, min, max int) bool {
	if len(s) < min || len(s) > max {
		return false
	}
	for _, c := range s {
		ok := (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.'
		if !ok {
			return false
		}
	}
	return true
}

func (e *Envelope) ValidateShape(maxRecipients, maxPayload int) error {
	if !ValidID(e.EventID, 8, 80) {
		return fmt.Errorf("invalid eventId")
	}
	if !ValidID(e.CountryID, 3, 64) {
		return fmt.Errorf("invalid countryId")
	}
	if !ValidID(e.SenderDeviceID, 16, 64) {
		return fmt.Errorf("invalid senderDeviceId")
	}
	if !ValidID(e.Type, 2, 64) {
		return fmt.Errorf("invalid type")
	}
	if e.CreatedAt <= 0 || e.CreatedAt > 4102444800000 { // before year 2100 in ms
		return fmt.Errorf("invalid createdAt")
	}
	if e.Seq < 0 {
		return fmt.Errorf("invalid seq")
	}
	if len(e.Recipients) == 0 || len(e.Recipients) > maxRecipients {
		return fmt.Errorf("invalid recipients count")
	}
	seen := make(map[string]struct{}, len(e.Recipients))
	for _, r := range e.Recipients {
		if !ValidID(r, 16, 64) {
			return fmt.Errorf("invalid recipient id")
		}
		if _, dup := seen[r]; dup {
			return fmt.Errorf("duplicate recipient")
		}
		seen[r] = struct{}{}
		p, ok := e.Payloads[r]
		if !ok || p == "" {
			return fmt.Errorf("missing payload for recipient")
		}
		raw, err := decodeB64(p)
		if err != nil {
			return fmt.Errorf("payload is not base64")
		}
		if len(raw) > maxPayload {
			return fmt.Errorf("payload too large")
		}
		wantHash := sha256.Sum256(raw)
		if e.PayloadHashes[r] != hex.EncodeToString(wantHash[:]) {
			return fmt.Errorf("payload hash mismatch")
		}
	}
	if len(e.Payloads) != len(e.Recipients) {
		return fmt.Errorf("payloads do not match recipients")
	}
	if len(e.PayloadHashes) != len(e.Recipients) {
		return fmt.Errorf("payload hashes do not match recipients")
	}
	// Structural sanity only; the relay never reads plaintext contents.
	if _, err := decodeB64(e.Signature); err != nil {
		return fmt.Errorf("invalid signature encoding")
	}
	return nil
}
