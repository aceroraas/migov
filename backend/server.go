package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"
)

type Server struct {
	cfg     config
	store   *Store
	version string
	started time.Time

	ipGeneral  *tokenBucketLimiter
	ipRegister *tokenBucketLimiter
	ipEvents   *tokenBucketLimiter
	devEvents  *tokenBucketLimiter
	devRead    *tokenBucketLimiter
	sem        chan struct{}
}

func NewServer(cfg config, store *Store, version string) *Server {
	return &Server{
		cfg:        cfg,
		store:      store,
		version:    version,
		started:    time.Now(),
		ipGeneral:  newTokenBucketLimiter(cfg.RateGeneralPerMin, maxInt(30, cfg.RateGeneralPerMin/3)),
		ipRegister: newTokenBucketLimiter(cfg.RateRegisterPerMin, maxInt(5, cfg.RateRegisterPerMin/2)),
		ipEvents:   newTokenBucketLimiter(cfg.RateWritePerMin, maxInt(15, cfg.RateWritePerMin/3)),
		devEvents:  newTokenBucketLimiter(cfg.RateWritePerMin, maxInt(20, cfg.RateWritePerMin/2)),
		devRead:    newTokenBucketLimiter(cfg.RateInboxPerMin, maxInt(20, cfg.RateInboxPerMin/3)),
		sem:        make(chan struct{}, cfg.GlobalConcurrency),
	}
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", s.handleHealth)
	mux.HandleFunc("POST /v1/devices/register", s.handleRegister)
	mux.Handle("POST /v1/events", s.auth(http.HandlerFunc(s.handlePutEvent)))
	mux.Handle("GET /v1/inbox", s.auth(http.HandlerFunc(s.handleInbox)))
	mux.Handle("POST /v1/acks", s.auth(http.HandlerFunc(s.handleAcks)))
	mux.Handle("GET /v1/me", s.auth(http.HandlerFunc(s.handleMe)))
	mux.Handle("POST /v1/country/delete", s.auth(http.HandlerFunc(s.handleCountryDelete)))
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		writeError(w, http.StatusNotFound, "not_found", "endpoint not found")
	})
	return s.recoverer(s.logging(s.security(ipExtract(mux))))
}

type statusWriter struct {
	http.ResponseWriter
	status int
}

func (w *statusWriter) WriteHeader(code int) {
	w.status = code
	w.ResponseWriter.WriteHeader(code)
}

func (s *Server) logging(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		sw := &statusWriter{ResponseWriter: w, status: 200}
		next.ServeHTTP(sw, r)
		dur := time.Since(start)
		if r.URL.Path != "/healthz" {
			log.Printf("%s %s %d %s %s", r.Method, r.URL.Path, sw.status, dur.Round(time.Millisecond), clientIPFromContext(r.Context()))
		}
	})
}

func (s *Server) recoverer(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if rec := recover(); rec != nil {
				log.Printf("panic: %v", rec)
				writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
			}
		}()
		next.ServeHTTP(w, r)
	})
}

func (s *Server) security(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Referrer-Policy", "no-referrer")
		h.Set("Cache-Control", "no-store")
		h.Set("Server", "migov-relay")
		h.Set("Strict-Transport-Security", "max-age=31536000")

		// Global concurrency cap: shed load quickly instead of melting the box.
		select {
		case s.sem <- struct{}{}:
			defer func() { <-s.sem }()
		default:
			w.Header().Set("Retry-After", "2")
			writeError(w, http.StatusServiceUnavailable, "busy", "relay busy, retry shortly")
			return
		}

		ip := clientIPFromContext(r.Context())
		if !s.ipGeneral.Allow(ip, time.Now()) {
			w.Header().Set("Retry-After", "5")
			writeError(w, http.StatusTooManyRequests, "rate_limited", "too many requests")
			return
		}
		next.ServeHTTP(w, r)
	})
}

type ctxKey int

const ipKey ctxKey = 1

func clientIPFromContext(ctx context.Context) string {
	if v, ok := ctx.Value(ipKey).(string); ok {
		return v
	}
	return "unknown"
}

func ipExtract(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		ip := ""
		// Only the local reverse proxy (Caddy) reaches this service. Caddy sets
		// X-Real-IP from CF-Connecting-IP; direct container tests may set it too.
		if v := strings.TrimSpace(r.Header.Get("X-Real-IP")); v != "" {
			if parsed := net.ParseIP(v); parsed != nil {
				ip = parsed.String()
			}
		}
		if ip == "" {
			if v := strings.TrimSpace(r.Header.Get("CF-Connecting-IP")); v != "" {
				if parsed := net.ParseIP(v); parsed != nil {
					ip = parsed.String()
				}
			}
		}
		if ip == "" {
			host, _, err := net.SplitHostPort(r.RemoteAddr)
			if err == nil {
				ip = host
			} else {
				ip = r.RemoteAddr
			}
		}
		next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), ipKey, ip)))
	})
}

type deviceCtxKey struct{}

func deviceFromContext(ctx context.Context) *Device {
	d, _ := ctx.Value(deviceCtxKey{}).(*Device)
	return d
}

func (s *Server) auth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		authz := r.Header.Get("Authorization")
		if !strings.HasPrefix(authz, "Bearer ") {
			writeError(w, http.StatusUnauthorized, "unauthorized", "missing bearer token")
			return
		}
		token := strings.TrimSpace(strings.TrimPrefix(authz, "Bearer "))
		if len(token) < 20 || len(token) > 128 {
			writeError(w, http.StatusUnauthorized, "unauthorized", "invalid token")
			return
		}
		dev, err := s.store.DeviceByToken(token)
		if err != nil {
			if errors.Is(err, ErrNotFound) {
				writeError(w, http.StatusUnauthorized, "unauthorized", "invalid token")
			} else {
				log.Printf("auth lookup: %v", err)
				writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
			}
			return
		}
		next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), deviceCtxKey{}, dev)))
	})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeError(w http.ResponseWriter, status int, code, message string) {
	writeJSON(w, status, map[string]any{"error": code, "message": message})
}

func decodeJSON(w http.ResponseWriter, r *http.Request, maxBytes int64, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, maxBytes)
	dec := json.NewDecoder(r.Body)
	if err := dec.Decode(dst); err != nil {
		return err
	}
	// Reject trailing garbage.
	var extra any
	if err := dec.Decode(&extra); err == nil {
		return fmt.Errorf("unexpected trailing json")
	}
	return nil
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":        true,
		"service":   "migov-relay",
		"version":   s.version,
		"time":      time.Now().UTC().Format(time.RFC3339),
		"uptimeSec": int64(time.Since(s.started).Seconds()),
	})
}

type registerRequest struct {
	DeviceID  string `json:"deviceId"`
	CountryID string `json:"countryId"`
	SigPubKey string `json:"sigPubKey"`
	EncPubKey string `json:"encPubKey"`
	Signature string `json:"signature"`
}

func (s *Server) handleRegister(w http.ResponseWriter, r *http.Request) {
	ip := clientIPFromContext(r.Context())
	if !s.ipRegister.Allow(ip, time.Now()) {
		w.Header().Set("Retry-After", "10")
		writeError(w, http.StatusTooManyRequests, "rate_limited", "too many registrations")
		return
	}
	var req registerRequest
	if err := decodeJSON(w, r, 16*1024, &req); err != nil {
		writeError(w, http.StatusBadRequest, "bad_json", "invalid request body")
		return
	}
	if !ValidID(req.DeviceID, 16, 64) || !ValidID(req.CountryID, 3, 64) {
		writeError(w, http.StatusBadRequest, "bad_request", "invalid deviceId or countryId")
		return
	}
	sigPub, err := decodeB64(req.SigPubKey)
	if err != nil || len(sigPub) != 32 {
		writeError(w, http.StatusBadRequest, "bad_request", "invalid sigPubKey")
		return
	}
	encPub, err := decodeB64(req.EncPubKey)
	if err != nil || len(encPub) != 32 {
		writeError(w, http.StatusBadRequest, "bad_request", "invalid encPubKey")
		return
	}
	derived, err := deviceIDFromSigKey(req.SigPubKey)
	if err != nil || derived != req.DeviceID {
		writeError(w, http.StatusBadRequest, "bad_request", "deviceId does not match public key")
		return
	}
	if err := verifyEd25519(req.SigPubKey, req.Signature, registerSigningString(req.DeviceID, req.CountryID, req.SigPubKey, req.EncPubKey)); err != nil {
		writeError(w, http.StatusBadRequest, "bad_signature", "registration proof invalid")
		return
	}
	now := time.Now().UnixMilli()
	token, err := s.store.Register(Device{
		ID:         req.DeviceID,
		CountryID:  req.CountryID,
		SigPubKey:  req.SigPubKey,
		EncPubKey:  req.EncPubKey,
		CreatedAt:  now,
		LastSeenAt: now,
	}, s.cfg.MaxDevicesCountry)
	if err != nil {
		switch {
		case errors.Is(err, ErrCountryDeleted):
			writeError(w, http.StatusGone, "country_deleted", "this country was deleted")
		case errors.Is(err, ErrQuota):
			writeError(w, http.StatusConflict, "country_full", "device limit reached for this country")
		case strings.Contains(err.Error(), "another country"):
			writeError(w, http.StatusConflict, "device_country_mismatch", "device already registered in another country")
		default:
			log.Printf("register: %v", err)
			writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{
		"deviceId":    req.DeviceID,
		"deviceToken": token,
		"serverTime":  now,
	})
}

func (s *Server) handlePutEvent(w http.ResponseWriter, r *http.Request) {
	dev := deviceFromContext(r.Context())
	ip := clientIPFromContext(r.Context())
	if !s.ipEvents.Allow(ip, time.Now()) || !s.devEvents.Allow(dev.ID, time.Now()) {
		w.Header().Set("Retry-After", "5")
		writeError(w, http.StatusTooManyRequests, "rate_limited", "too many events, slow down")
		return
	}
	var env Envelope
	if err := decodeJSON(w, r, s.cfg.MaxBodyBytes, &env); err != nil {
		writeError(w, http.StatusBadRequest, "bad_json", "invalid envelope body")
		return
	}
	if err := env.ValidateShape(s.cfg.MaxRecipients, s.cfg.MaxEventPayload); err != nil {
		writeError(w, http.StatusBadRequest, "bad_envelope", err.Error())
		return
	}
	if env.CountryID != dev.CountryID {
		writeError(w, http.StatusForbidden, "country_mismatch", "envelope country does not match device")
		return
	}
	if env.SenderDeviceID != dev.ID || env.SenderPubKey != dev.SigPubKey {
		writeError(w, http.StatusForbidden, "sender_mismatch", "sender does not match authenticated device")
		return
	}
	if err := verifyEd25519(env.SenderPubKey, env.Signature, envelopeSigningString(&env)); err != nil {
		writeError(w, http.StatusBadRequest, "bad_signature", "envelope signature invalid")
		return
	}
	seq, duplicate, err := s.store.PutEvent(&env, s.cfg.MessageTTL, s.cfg.MaxPendingPerDev, s.cfg.MaxPendingCountry)
	if err != nil {
		switch {
		case errors.Is(err, ErrUnknownRecp):
			writeError(w, http.StatusUnprocessableEntity, "unknown_recipient", "recipient is not registered in this country")
		case errors.Is(err, ErrQuota):
			w.Header().Set("Retry-After", "60")
			writeError(w, http.StatusTooManyRequests, "mailbox_full", "mailbox quota reached")
		case strings.Contains(err.Error(), "collision"):
			writeError(w, http.StatusConflict, "event_collision", "eventId already used by another sender")
		default:
			log.Printf("put event: %v", err)
			writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
		}
		return
	}
	status := http.StatusCreated
	if duplicate {
		status = http.StatusOK
	}
	writeJSON(w, status, map[string]any{
		"eventId":   env.EventID,
		"serverSeq": seq,
		"duplicate": duplicate,
	})
}

func (s *Server) handleInbox(w http.ResponseWriter, r *http.Request) {
	dev := deviceFromContext(r.Context())
	if !s.devRead.Allow(dev.ID, time.Now()) {
		w.Header().Set("Retry-After", "3")
		writeError(w, http.StatusTooManyRequests, "rate_limited", "too many inbox requests, slow down")
		return
	}
	limit := 100
	if v := r.URL.Query().Get("limit"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			if n < 1 {
				n = 1
			}
			if n > 200 {
				n = 200
			}
			limit = n
		}
	}
	waitSec := 0
	if v := r.URL.Query().Get("wait"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			if n < 0 {
				n = 0
			}
			if n > 25 {
				n = 25
			}
			waitSec = n
		}
	}

	deadline := time.Now().Add(time.Duration(waitSec) * time.Second)
	for {
		items, pending, err := s.store.Inbox(dev.ID, limit)
		if err != nil {
			log.Printf("inbox: %v", err)
			writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
			return
		}
		if len(items) > 0 || time.Now().After(deadline) || waitSec == 0 {
			events := make([]Envelope, 0, len(items))
			for _, it := range items {
				events = append(events, it.Envelope)
			}
			writeJSON(w, http.StatusOK, map[string]any{
				"events":     events,
				"pending":    pending,
				"serverTime": time.Now().UnixMilli(),
			})
			return
		}
		select {
		case <-r.Context().Done():
			return
		case <-time.After(400 * time.Millisecond):
		}
	}
}

type ackRequest struct {
	EventIDs []string `json:"eventIds"`
}

func (s *Server) handleAcks(w http.ResponseWriter, r *http.Request) {
	dev := deviceFromContext(r.Context())
	if !s.devRead.Allow(dev.ID, time.Now()) {
		w.Header().Set("Retry-After", "3")
		writeError(w, http.StatusTooManyRequests, "rate_limited", "too many ack requests, slow down")
		return
	}
	var req ackRequest
	if err := decodeJSON(w, r, 64*1024, &req); err != nil {
		writeError(w, http.StatusBadRequest, "bad_json", "invalid request body")
		return
	}
	if len(req.EventIDs) == 0 {
		writeJSON(w, http.StatusOK, map[string]any{"acked": 0})
		return
	}
	if len(req.EventIDs) > 200 {
		writeError(w, http.StatusBadRequest, "bad_request", "too many eventIds")
		return
	}
	for _, id := range req.EventIDs {
		if !ValidID(id, 8, 80) {
			writeError(w, http.StatusBadRequest, "bad_request", "invalid eventId")
			return
		}
	}
	acked, err := s.store.Ack(dev.ID, req.EventIDs, s.cfg.MessageTTL)
	if err != nil {
		log.Printf("ack: %v", err)
		writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"acked": acked})
}

type deleteCountryRequest struct {
	RequestedAt int64  `json:"requestedAt"`
	Signature   string `json:"signature"`
}

// handleCountryDelete purges all relay-side data for the authenticated device's country.
// The relay still does not know roles or business rules: it validates only the device's
// Ed25519 signature over migov-country-delete-v1 + countryId + deviceId + requestedAt.
// The app enforces that only Government (with PIN) can trigger it.
func (s *Server) handleCountryDelete(w http.ResponseWriter, r *http.Request) {
	dev := deviceFromContext(r.Context())
	ip := clientIPFromContext(r.Context())
	if !s.ipEvents.Allow(ip, time.Now()) || !s.devEvents.Allow(dev.ID, time.Now()) {
		w.Header().Set("Retry-After", "5")
		writeError(w, http.StatusTooManyRequests, "rate_limited", "too many requests, slow down")
		return
	}
	var req deleteCountryRequest
	if err := decodeJSON(w, r, 16*1024, &req); err != nil {
		writeError(w, http.StatusBadRequest, "bad_json", "invalid request body")
		return
	}
	now := time.Now().UnixMilli()
	if req.RequestedAt <= 0 || req.RequestedAt < now-5*60*1000 || req.RequestedAt > now+5*60*1000 {
		writeError(w, http.StatusBadRequest, "bad_request", "stale or invalid requestedAt")
		return
	}
	if err := verifyEd25519(dev.SigPubKey, req.Signature, countryDeleteSigningString(dev.CountryID, dev.ID, req.RequestedAt)); err != nil {
		writeError(w, http.StatusBadRequest, "bad_signature", "country delete proof invalid")
		return
	}
	if err := s.store.DeleteCountry(dev.CountryID); err != nil {
		log.Printf("delete country: %v", err)
		writeError(w, http.StatusInternalServerError, "internal_error", "internal error")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"deleted":    true,
		"countryId":  dev.CountryID,
		"serverTime": now,
	})
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request) {
	dev := deviceFromContext(r.Context())
	writeJSON(w, http.StatusOK, map[string]any{
		"deviceId":   dev.ID,
		"countryId":  dev.CountryID,
		"createdAt":  dev.CreatedAt,
		"serverTime": time.Now().UnixMilli(),
	})
}
