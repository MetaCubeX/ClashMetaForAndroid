package tunnel

import (
	"errors"
	"fmt"
	"time"

	"github.com/metacubex/mihomo/constant/provider"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
)

var ErrInvalidType = errors.New("invalid type")

type Provider struct {
	Name        string `json:"name"`
	VehicleType string `json:"vehicleType"`
	Type        string `json:"type"`
	UpdatedAt   int64  `json:"updatedAt"`
}

func QueryProviders() []*Provider {
	r := tunnel.RuleProviders()
	p := tunnel.Providers()

	result := make([]*Provider, 0, len(r)+len(p))
	add := func(p provider.Provider) {
		if p.VehicleType() == provider.Compatible {
			return
		}

		var updatedAt time.Time
		if s, ok := p.(interface{ UpdatedAt() time.Time }); ok {
			updatedAt = s.UpdatedAt()
		}

		result = append(result, &Provider{
			Name:        p.Name(),
			VehicleType: p.VehicleType().String(),
			Type:        p.Type().String(),
			UpdatedAt:   updatedAt.UnixNano() / 1_000_000,
		})
	}

	for _, rule := range r {
		add(rule)
	}
	for _, proxy := range p {
		add(proxy)
	}

	return result
}

func UpdateProvider(t string, name string) error {
	var p provider.Provider
	switch t {
	case "Rule":
		p = tunnel.RuleProviders()[name]
	case "Proxy":
		p = tunnel.Providers()[name]
	default:
		log.Warnln("Updating provider %s: %s", name, ErrInvalidType)
		return ErrInvalidType
	}
	if p == nil {
		return fmt.Errorf("%s not found", name)
	}

	err := p.Update()
	if err != nil {
		log.Warnln("Updating provider %s: %s", name, err.Error())
	}

	return err
}
