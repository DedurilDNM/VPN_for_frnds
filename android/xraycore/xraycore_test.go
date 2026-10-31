package xraycore

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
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

// TestProbeE2E: проба через настоящий VLESS+Reality к серверу CI, конфиг — ровно тот, что строит приложение
// (без TUN-входа). Ложные неудачи пробы на телефоне означали бы лишние переподключения туннеля.
func TestProbeE2E(t *testing.T) {
	path := os.Getenv("XRAY_E2E_CONFIG")
	if path == "" {
		t.Skip("XRAY_E2E_CONFIG not set")
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	var cfg map[string]any
	if err := json.Unmarshal(raw, &cfg); err != nil {
		t.Fatal(err)
	}
	cfg["inbounds"] = []any{}
	text, _ := json.Marshal(cfg)
	if err := Start(string(text), 0); err != nil {
		t.Fatal(err)
	}
	defer Stop()
	for i := 0; i < 5; i++ {
		code, err := Probe("http://www.gstatic.com/generate_204", 8000)
		if err != nil || code != http.StatusNoContent {
			t.Fatalf("probe %d through VLESS: code=%d err=%v", i, code, err)
		}
	}
}
