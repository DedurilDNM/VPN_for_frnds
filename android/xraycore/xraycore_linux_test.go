//go:build linux

package xraycore

import (
	"os"
	"runtime"
	"testing"
	"time"
)

// Требует root (создаёт TUN-интерфейс): в CI запускается через sudo.
const tunConfig = `{
  "log": {"loglevel": "error"},
  "inbounds": [{"tag": "tun-in", "port": 0, "protocol": "tun", "settings": {"name": "xtest0", "MTU": 1500}}],
  "outbounds": [{"protocol": "freedom"}]
}`

func TestStartStopDoesNotLeakTunReader(t *testing.T) {
	if os.Geteuid() != 0 {
		t.Skip("needs root for TUN")
	}
	run := func() {
		if err := Start(tunConfig, 0); err != nil {
			t.Fatal(err)
		}
		time.Sleep(300 * time.Millisecond)
		if err := Stop(); err != nil {
			t.Fatal(err)
		}
	}
	run() // прогрев: глобальные горутины Xray/Go
	time.Sleep(500 * time.Millisecond)
	base := runtime.NumGoroutine()
	for i := 0; i < 5; i++ {
		run()
	}
	time.Sleep(500 * time.Millisecond)
	if n := runtime.NumGoroutine(); n > base+2 {
		t.Fatalf("goroutines grew from %d to %d after 5 start/stop cycles: TUN stack not closed", base, n)
	}
	if err := Stop(); err != nil { // повторный Stop безопасен
		t.Fatal(err)
	}
}
