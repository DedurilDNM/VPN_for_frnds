// Package xraycore — минимальная gomobile-обёртка над Xray-core для Android-приложения.
// TUN-дескриптор от VpnService передаётся через переменную окружения xray.tun.fd (proxy/tun, tun_android.go).
package xraycore

import (
	"os"
	"strconv"
	"sync"

	"github.com/xtls/xray-core/core"
	_ "github.com/xtls/xray-core/main/distro/all"
)

var (
	mu       sync.Mutex
	instance *core.Instance
)

// Start запускает Xray с JSON-конфигом. tunFd — дескриптор из VpnService.Builder.establish().
func Start(configJSON string, tunFd int32) error {
	mu.Lock()
	defer mu.Unlock()
	if instance != nil {
		_ = instance.Close()
		instance = nil
	}
	fd := strconv.Itoa(int(tunFd))
	os.Setenv("xray.tun.fd", fd)
	os.Setenv("XRAY_TUN_FD", fd)
	inst, err := core.StartInstance("json", []byte(configJSON))
	if err != nil {
		return err
	}
	instance = inst
	return nil
}

// Stop останавливает Xray (дескриптор TUN закрывает вызывающая сторона).
func Stop() error {
	mu.Lock()
	defer mu.Unlock()
	if instance == nil {
		return nil
	}
	err := instance.Close()
	instance = nil
	return err
}

// Version — версия Xray-core.
func Version() string {
	return core.Version()
}
