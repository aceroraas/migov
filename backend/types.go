package main

// Envelope is the only unit the relay stores and forwards. Payloads are
// opaque, encrypted per recipient device; the relay never reads them.
type Envelope struct {
	EventID        string            `json:"eventId"`
	CountryID      string            `json:"countryId"`
	SenderDeviceID string            `json:"senderDeviceId"`
	SenderPubKey   string            `json:"senderPubKey"`
	CreatedAt      int64             `json:"createdAt"`
	Seq            int64             `json:"seq"`
	Type           string            `json:"type"`
	Recipients     []string          `json:"recipients"`
	Payloads       map[string]string `json:"payloads"`
	PayloadHashes  map[string]string `json:"payloadHashes"`
	Signature      string            `json:"signature"`
	// ServerSeq is assigned by the relay and never signed by the sender.
	ServerSeq int64 `json:"serverSeq,omitempty"`
}
