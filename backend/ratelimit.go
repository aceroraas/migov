package main

import (
	"sync"
	"time"
)

// tokenBucketLimiter is a small per-key token bucket with lazy refill and
// periodic eviction of idle keys.
type tokenBucketLimiter struct {
	mu      sync.Mutex
	buckets map[string]*bucket
	rate    float64 // tokens per second
	burst   float64
	lastGC  time.Time
}

type bucket struct {
	tokens float64
	last   time.Time
}

func newTokenBucketLimiter(perMinute int, burst int) *tokenBucketLimiter {
	if burst <= 0 {
		burst = 1
	}
	return &tokenBucketLimiter{
		buckets: make(map[string]*bucket),
		rate:    float64(perMinute) / 60.0,
		burst:   float64(burst),
		lastGC:  time.Now(),
	}
}

func (l *tokenBucketLimiter) Allow(key string, now time.Time) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	b, ok := l.buckets[key]
	if !ok {
		b = &bucket{tokens: l.burst, last: now}
		l.buckets[key] = b
	}
	elapsed := now.Sub(b.last).Seconds()
	if elapsed > 0 {
		b.tokens += elapsed * l.rate
		if b.tokens > l.burst {
			b.tokens = l.burst
		}
		b.last = now
	}
	if b.tokens < 1 {
		return false
	}
	b.tokens--
	if now.Sub(l.lastGC) > 5*time.Minute {
		cutoff := now.Add(-10 * time.Minute)
		for k, v := range l.buckets {
			if v.last.Before(cutoff) {
				delete(l.buckets, k)
			}
		}
		l.lastGC = now
	}
	return true
}
