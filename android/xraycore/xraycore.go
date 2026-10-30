// Package xraycore — минимальная gomobile-обёртка над Xray-core для Android-приложения.
// TUN-дескриптор от VpnService передаётся через переменную окружения xray.tun.fd (proxy/tun, tun_android.go).
package xraycore

import (
	"context"
	"os"
	"reflect"
	"strconv"
	"sync"
	"unsafe"

	"github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/features/inbound"
	_ "github.com/xtls/xray-core/main/distro/all"
	"github.com/xtls/xray-core/proxy"
)

// TunTag — tag TUN-входа в конфиге приложения (ConfigBuilder.kt).
const TunTag = "tun-in"

var (
	mu       sync.Mutex
	instance *core.Instance
)

// Start запускает Xray с JSON-конфигом. tunFd — дескриптор из VpnService.Builder.establish().
func Start(configJSON string, tunFd int32) error {
	mu.Lock()
	defer mu.Unlock()
	if instance != nil {
		closeInstance()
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
	return closeInstance()
}

func closeInstance() error {
	closeTunStack(instance)
	err := instance.Close()
	instance = nil
	return err
}

// closeTunStack останавливает gvisor-стек и TUN-устройство TUN-входа. Xray-core (proxy/tun.Handler) сам их
// не закрывает: без этого после каждого отключения остаётся поток, читающий старый дескриптор TUN.
// Поля неэкспортируемые — достаём через reflect; если структура в Xray изменится, просто ничего не делаем.
// На Android AndroidTun.Close() ничего не делает — дескриптор закрывает VpnService.
func closeTunStack(inst *core.Instance) {
	im, ok := inst.GetFeature(inbound.ManagerType()).(inbound.Manager)
	if !ok {
		return
	}
	h, err := im.GetHandler(context.Background(), TunTag)
	if err != nil {
		return
	}
	gi, ok := h.(proxy.GetInbound)
	if !ok {
		return
	}
	stack := field(reflect.ValueOf(gi.GetInbound()), "stack")
	tun := field(stack, "tun")
	closeValue(stack) // сначала стек: Attach(nil) будит и дожидается читателя (StopFD)
	closeValue(tun)
}

// field возвращает неэкспортируемое поле-интерфейс структуры по указателю (или невалидное значение).
func field(v reflect.Value, name string) reflect.Value {
	if !v.IsValid() {
		return reflect.Value{}
	}
	if v.Kind() == reflect.Interface {
		if v.IsNil() {
			return reflect.Value{}
		}
		v = v.Elem()
	}
	if v.Kind() != reflect.Ptr || v.IsNil() {
		return reflect.Value{}
	}
	f := v.Elem().FieldByName(name)
	if !f.IsValid() || f.Kind() != reflect.Interface || f.IsNil() {
		return reflect.Value{}
	}
	return reflect.NewAt(f.Type(), unsafe.Pointer(f.UnsafeAddr())).Elem()
}

func closeValue(v reflect.Value) {
	if !v.IsValid() {
		return
	}
	if c, ok := v.Interface().(interface{ Close() error }); ok {
		_ = c.Close()
	}
}
