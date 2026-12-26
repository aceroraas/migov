package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"time"

	_ "modernc.org/sqlite"
)

var (
	ErrDuplicate      = errors.New("duplicate")
	ErrNotFound       = errors.New("not found")
	ErrQuota          = errors.New("quota exceeded")
	ErrUnknownRecp    = errors.New("unknown recipient")
	ErrCountryDeleted = errors.New("country deleted")
)

type Device struct {
	ID         string
	CountryID  string
	SigPubKey  string
	EncPubKey  string
	CreatedAt  int64
	LastSeenAt int64
}

type Store struct {
	db *sql.DB
}

func OpenStore(path string) (*Store, error) {
	if path != ":memory:" {
		if err := os.MkdirAll(filepath.Dir(path), 0o750); err != nil {
			return nil, err
		}
	}
	dsn := path
	if path != ":memory:" {
		dsn = "file:" + path + "?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=synchronous(NORMAL)&_pragma=foreign_keys(ON)"
	}
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	// SQLite handles one writer at a time; serialising connections avoids SQLITE_BUSY storms.
	db.SetMaxOpenConns(1)
	if _, err := db.Exec(schema); err != nil {
		db.Close()
		return nil, err
	}
	return &Store{db: db}, nil
}

func (s *Store) Close() error { return s.db.Close() }

const schema = `
CREATE TABLE IF NOT EXISTS devices (
  device_id TEXT PRIMARY KEY,
  country_id TEXT NOT NULL,
  sig_pub_key TEXT NOT NULL,
  enc_pub_key TEXT NOT NULL,
  token_hash TEXT NOT NULL UNIQUE,
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_devices_country ON devices(country_id);
CREATE TABLE IF NOT EXISTS events (
  event_id TEXT PRIMARY KEY,
  country_id TEXT NOT NULL,
  sender_device_id TEXT NOT NULL,
  server_seq INTEGER NOT NULL UNIQUE,
  created_at INTEGER NOT NULL,
  envelope TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS deliveries (
  device_id TEXT NOT NULL,
  event_id TEXT NOT NULL,
  delivered_at INTEGER,
  PRIMARY KEY (device_id, event_id),
  FOREIGN KEY (event_id) REFERENCES events(event_id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_deliveries_event ON deliveries(event_id);
CREATE INDEX IF NOT EXISTS idx_deliveries_device ON deliveries(device_id, event_id);
CREATE TABLE IF NOT EXISTS tombstones (
  event_id TEXT PRIMARY KEY,
  country_id TEXT NOT NULL,
  sender_device_id TEXT NOT NULL,
  server_seq INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS meta (
  key TEXT PRIMARY KEY,
  value INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS deleted_countries (
  country_id TEXT PRIMARY KEY,
  deleted_at INTEGER NOT NULL
);
INSERT OR IGNORE INTO meta(key, value) VALUES ('server_seq', 0);
`

func hashToken(token string) string {
	h := sha256.Sum256([]byte(token))
	return hex.EncodeToString(h[:])
}

func randomToken() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

// Register stores a device and returns an opaque bearer token. Re-registering
// the same device (proven by its Ed25519 key) rotates the token.
func (s *Store) Register(d Device, maxPerCountry int) (string, error) {
	token, err := randomToken()
	if err != nil {
		return "", err
	}
	tokenHash := hashToken(token)
	tx, err := s.db.Begin()
	if err != nil {
		return "", err
	}
	defer tx.Rollback()

	var deleted int
	if err := tx.QueryRow(`SELECT COUNT(*) FROM deleted_countries WHERE country_id=?`, d.CountryID).Scan(&deleted); err != nil {
		return "", err
	}
	if deleted > 0 {
		return "", ErrCountryDeleted
	}

	var existingCountry string
	err = tx.QueryRow(`SELECT country_id FROM devices WHERE device_id=?`, d.ID).Scan(&existingCountry)
	if err == nil {
		if existingCountry != d.CountryID {
			return "", fmt.Errorf("device already registered in another country")
		}
		if _, err := tx.Exec(`UPDATE devices SET sig_pub_key=?, enc_pub_key=?, token_hash=?, last_seen_at=? WHERE device_id=?`,
			d.SigPubKey, d.EncPubKey, tokenHash, d.LastSeenAt, d.ID); err != nil {
			return "", err
		}
	} else if errors.Is(err, sql.ErrNoRows) {
		var count int
		if err := tx.QueryRow(`SELECT COUNT(*) FROM devices WHERE country_id=?`, d.CountryID).Scan(&count); err != nil {
			return "", err
		}
		if count >= maxPerCountry {
			return "", ErrQuota
		}
		if _, err := tx.Exec(`INSERT INTO devices(device_id,country_id,sig_pub_key,enc_pub_key,token_hash,created_at,last_seen_at) VALUES(?,?,?,?,?,?,?)`,
			d.ID, d.CountryID, d.SigPubKey, d.EncPubKey, tokenHash, d.CreatedAt, d.LastSeenAt); err != nil {
			return "", err
		}
	} else {
		return "", err
	}
	if err := tx.Commit(); err != nil {
		return "", err
	}
	return token, nil
}

func (s *Store) DeviceByToken(token string) (*Device, error) {
	row := s.db.QueryRow(`SELECT device_id,country_id,sig_pub_key,enc_pub_key,created_at,last_seen_at FROM devices WHERE token_hash=?`, hashToken(token))
	var d Device
	if err := row.Scan(&d.ID, &d.CountryID, &d.SigPubKey, &d.EncPubKey, &d.CreatedAt, &d.LastSeenAt); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return &d, nil
}

func (s *Store) DeviceByID(id string) (*Device, error) {
	row := s.db.QueryRow(`SELECT device_id,country_id,sig_pub_key,enc_pub_key,created_at,last_seen_at FROM devices WHERE device_id=?`, id)
	var d Device
	if err := row.Scan(&d.ID, &d.CountryID, &d.SigPubKey, &d.EncPubKey, &d.CreatedAt, &d.LastSeenAt); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return &d, nil
}

// PutEvent stores an envelope and queues one delivery per recipient.
// Returns (serverSeq, duplicate, error).
func (s *Store) PutEvent(env *Envelope, ttl time.Duration, maxPendingDev, maxPendingCountry int) (int64, bool, error) {
	tx, err := s.db.Begin()
	if err != nil {
		return 0, false, err
	}
	defer tx.Rollback()

	// Already delivered (or pending): idempotent retry.
	var existingSeq int64
	var existingSender string
	if err := tx.QueryRow(`SELECT server_seq, sender_device_id FROM events WHERE event_id=?`, env.EventID).Scan(&existingSeq, &existingSender); err == nil {
		if existingSender != env.SenderDeviceID {
			return 0, false, fmt.Errorf("eventId collision")
		}
		return existingSeq, true, nil
	}
	if err := tx.QueryRow(`SELECT server_seq, sender_device_id FROM tombstones WHERE event_id=? AND expires_at>?`, env.EventID, time.Now().UnixMilli()).Scan(&existingSeq, &existingSender); err == nil {
		if existingSender != env.SenderDeviceID {
			return 0, false, fmt.Errorf("eventId collision")
		}
		return existingSeq, true, nil
	}

	// Recipients must be registered in the same country.
	for _, r := range env.Recipients {
		var country string
		if err := tx.QueryRow(`SELECT country_id FROM devices WHERE device_id=?`, r).Scan(&country); err != nil {
			if errors.Is(err, sql.ErrNoRows) {
				return 0, false, fmt.Errorf("%w: %s", ErrUnknownRecp, r)
			}
			return 0, false, err
		}
		if country != env.CountryID {
			return 0, false, fmt.Errorf("%w: %s", ErrUnknownRecp, r)
		}
	}

	// Storage quotas to contain abuse.
	var pendingCountry int
	if err := tx.QueryRow(`SELECT COUNT(*) FROM events WHERE country_id=? AND expires_at>?`, env.CountryID, time.Now().UnixMilli()).Scan(&pendingCountry); err != nil {
		return 0, false, err
	}
	if pendingCountry >= maxPendingCountry {
		return 0, false, ErrQuota
	}
	for _, r := range env.Recipients {
		var pending int
		if err := tx.QueryRow(`SELECT COUNT(*) FROM deliveries d JOIN events e ON e.event_id=d.event_id WHERE d.device_id=? AND e.expires_at>?`, r, time.Now().UnixMilli()).Scan(&pending); err != nil {
			return 0, false, err
		}
		if pending >= maxPendingDev {
			return 0, false, ErrQuota
		}
	}

	var seq int64
	if err := tx.QueryRow(`UPDATE meta SET value=value+1 WHERE key='server_seq' RETURNING value`).Scan(&seq); err != nil {
		return 0, false, err
	}
	raw, err := json.Marshal(env)
	if err != nil {
		return 0, false, err
	}
	now := time.Now().UnixMilli()
	if _, err := tx.Exec(`INSERT INTO events(event_id,country_id,sender_device_id,server_seq,created_at,envelope,expires_at) VALUES(?,?,?,?,?,?,?)`,
		env.EventID, env.CountryID, env.SenderDeviceID, seq, env.CreatedAt, string(raw), now+ttl.Milliseconds()); err != nil {
		return 0, false, err
	}
	for _, r := range env.Recipients {
		if _, err := tx.Exec(`INSERT INTO deliveries(device_id,event_id) VALUES(?,?)`, r, env.EventID); err != nil {
			return 0, false, err
		}
	}
	if err := tx.Commit(); err != nil {
		return 0, false, err
	}
	return seq, false, nil
}

type InboxItem struct {
	Envelope  Envelope
	ServerSeq int64
}

// Inbox returns unacknowledged envelopes for a device, trimmed so only that
// device's ciphertext is included.
func (s *Store) Inbox(deviceID string, limit int) ([]InboxItem, int, error) {
	rows, err := s.db.Query(`SELECT e.server_seq, e.envelope FROM deliveries d JOIN events e ON e.event_id=d.event_id WHERE d.device_id=? AND e.expires_at>? ORDER BY e.server_seq ASC LIMIT ?`,
		deviceID, time.Now().UnixMilli(), limit)
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()

	items := make([]InboxItem, 0, limit)
	for rows.Next() {
		var seq int64
		var raw string
		if err := rows.Scan(&seq, &raw); err != nil {
			return nil, 0, err
		}
		var env Envelope
		if err := json.Unmarshal([]byte(raw), &env); err != nil {
			continue
		}
		payload, ok := env.Payloads[deviceID]
		if !ok {
			continue
		}
		env.Payloads = map[string]string{deviceID: payload}
		env.ServerSeq = seq
		items = append(items, InboxItem{Envelope: env, ServerSeq: seq})
	}
	if err := rows.Err(); err != nil {
		return nil, 0, err
	}
	var pending int
	_ = s.db.QueryRow(`SELECT COUNT(*) FROM deliveries d JOIN events e ON e.event_id=d.event_id WHERE d.device_id=? AND e.expires_at>?`, deviceID, time.Now().UnixMilli()).Scan(&pending)
	return items, pending, nil
}

// Ack removes a device's delivery. When no deliveries remain, the envelope is
// dropped and replaced by a small tombstone so retries stay idempotent.
func (s *Store) Ack(deviceID string, eventIDs []string, ttl time.Duration) (int, error) {
	tx, err := s.db.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	acked := 0
	for _, id := range eventIDs {
		res, err := tx.Exec(`DELETE FROM deliveries WHERE device_id=? AND event_id=?`, deviceID, id)
		if err != nil {
			return 0, err
		}
		n, _ := res.RowsAffected()
		if n == 0 {
			continue
		}
		acked++
		var left int
		if err := tx.QueryRow(`SELECT COUNT(*) FROM deliveries WHERE event_id=?`, id).Scan(&left); err != nil {
			return 0, err
		}
		if left == 0 {
			var country, sender string
			var seq int64
			err := tx.QueryRow(`SELECT country_id, sender_device_id, server_seq FROM events WHERE event_id=?`, id).Scan(&country, &sender, &seq)
			if err == nil {
				if _, err := tx.Exec(`INSERT OR REPLACE INTO tombstones(event_id,country_id,sender_device_id,server_seq,expires_at) VALUES(?,?,?,?,?)`,
					id, country, sender, seq, time.Now().Add(ttl).UnixMilli()); err != nil {
					return 0, err
				}
				if _, err := tx.Exec(`DELETE FROM events WHERE event_id=?`, id); err != nil {
					return 0, err
				}
			}
		}
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return acked, nil
}

// DeleteCountry purges every relay record for a country (devices, envelopes, deliveries,
// tombstones) and keeps only a tiny deletion marker so old devices receive 410 country_deleted
// on their next registration attempt and wipe themselves instead of recreating the country.
func (s *Store) DeleteCountry(countryID string) error {
	tx, err := s.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.Exec(`DELETE FROM deliveries WHERE event_id IN (SELECT event_id FROM events WHERE country_id=?)`, countryID); err != nil {
		return err
	}
	if _, err := tx.Exec(`DELETE FROM events WHERE country_id=?`, countryID); err != nil {
		return err
	}
	if _, err := tx.Exec(`DELETE FROM tombstones WHERE country_id=?`, countryID); err != nil {
		return err
	}
	if _, err := tx.Exec(`DELETE FROM devices WHERE country_id=?`, countryID); err != nil {
		return err
	}
	if _, err := tx.Exec(`INSERT OR REPLACE INTO deleted_countries(country_id, deleted_at) VALUES(?,?)`, countryID, time.Now().UnixMilli()); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Store) CountDevicesCountry(countryID string) (int, error) {
	var n int
	err := s.db.QueryRow(`SELECT COUNT(*) FROM devices WHERE country_id=?`, countryID).Scan(&n)
	return n, err
}

// Janitor periodically removes expired pending envelopes and tombstones.
func (s *Store) Janitor(ctx context.Context, ttl time.Duration) {
	ticker := time.NewTicker(10 * time.Minute)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			now := time.Now().UnixMilli()
			if _, err := s.db.Exec(`DELETE FROM events WHERE expires_at<=?`, now); err != nil {
				log.Printf("janitor events: %v", err)
			}
			if _, err := s.db.Exec(`DELETE FROM tombstones WHERE expires_at<=?`, now); err != nil {
				log.Printf("janitor tombstones: %v", err)
			}
			if _, err := s.db.Exec(`PRAGMA wal_checkpoint(TRUNCATE)`); err != nil {
				log.Printf("janitor checkpoint: %v", err)
			}
		}
	}
}
