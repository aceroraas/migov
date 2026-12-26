// MIGOV relay: dumb store-and-forward mailbox for signed, encrypted envelopes.
// It never interprets ledger rules, balances, budgets or approvals.
package main

import (
	"context"
	"errors"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"
)

const version = "1.2.0"

type config struct {
	Addr               string
	DBPath             string
	MaxBodyBytes       int64
	MaxEventPayload    int
	MaxRecipients      int
	MaxDevicesCountry  int
	MaxPendingPerDev   int
	MaxPendingCountry  int
	MessageTTL         time.Duration
	RateGeneralPerMin  int
	RateWritePerMin    int
	RateInboxPerMin    int
	RateRegisterPerMin int
	GlobalConcurrency  int
}

func envStr(key, def string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return def
}

func envInt(key string, def int) int {
	if v := os.Getenv(key); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return def
}

func loadConfig() config {
	ttlDays := envInt("MESSAGE_TTL_DAYS", 30)
	return config{
		Addr:               envStr("LISTEN_ADDR", ":8090"),
		DBPath:             envStr("DB_PATH", "/data/relay.db"),
		MaxBodyBytes:       int64(envInt("MAX_BODY_BYTES", 512*1024)),
		MaxEventPayload:    envInt("MAX_PAYLOAD_BYTES", 160*1024),
		MaxRecipients:      envInt("MAX_RECIPIENTS", 64),
		MaxDevicesCountry:  envInt("MAX_DEVICES_PER_COUNTRY", 32),
		MaxPendingPerDev:   envInt("MAX_PENDING_PER_DEVICE", 2000),
		MaxPendingCountry:  envInt("MAX_PENDING_PER_COUNTRY", 20000),
		MessageTTL:         time.Duration(ttlDays) * 24 * time.Hour,
		RateGeneralPerMin:  envInt("RATE_GENERAL_PER_MIN", 600),
		RateWritePerMin:    envInt("RATE_WRITE_PER_MIN", 90),
		RateInboxPerMin:    envInt("RATE_INBOX_PER_MIN", 120),
		RateRegisterPerMin: envInt("RATE_REGISTER_PER_MIN", 12),
		GlobalConcurrency:  envInt("GLOBAL_CONCURRENCY", 128),
	}
}

func main() {
	cfg := loadConfig()
	store, err := OpenStore(cfg.DBPath)
	if err != nil {
		log.Fatalf("open store: %v", err)
	}
	defer store.Close()

	srv := NewServer(cfg, store, version)

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	go store.Janitor(ctx, cfg.MessageTTL)

	httpServer := &http.Server{
		Addr:              cfg.Addr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       20 * time.Second,
		WriteTimeout:      45 * time.Second,
		IdleTimeout:       90 * time.Second,
		MaxHeaderBytes:    16 * 1024,
	}

	go func() {
		log.Printf("migov-relay %s listening on %s (db=%s, ttl=%s)", version, cfg.Addr, cfg.DBPath, cfg.MessageTTL)
		if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("http server: %v", err)
		}
	}()

	<-ctx.Done()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpServer.Shutdown(shutdownCtx)
	log.Print("migov-relay stopped")
}
