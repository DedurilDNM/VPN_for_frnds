package xraycore

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestProbe(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	defer srv.Close()

	if _, err := Probe(srv.URL, 2000); err == nil {
		t.Fatal("probe without running core must fail")
	}

	// живой путь: трафик пробы идёт через ядро (freedom) и доходит до сервера
	if err := Start(`{"log":{"loglevel":"error"},"outbounds":[{"protocol":"freedom"}]}`, 0); err != nil {
		t.Fatal(err)
	}
	if code, err := Probe(srv.URL, 5000); err != nil || code != http.StatusNoContent {
		t.Fatalf("probe via freedom: code=%d err=%v", code, err)
	}

	// мёртвый путь: ядро всё глотает — проба должна упасть по таймауту
	if err := Start(`{"log":{"loglevel":"error"},"outbounds":[{"protocol":"blackhole"}]}`, 0); err != nil {
		t.Fatal(err)
	}
	if code, err := Probe(srv.URL, 1500); err == nil {
		t.Fatalf("probe via blackhole must fail, got code=%d", code)
	}
	if err := Stop(); err != nil {
		t.Fatal(err)
	}
}
