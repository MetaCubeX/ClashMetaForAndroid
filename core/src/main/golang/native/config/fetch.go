package config

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	U "net/url"
	"os"
	P "path"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"

	"cfa/native/app"

	"github.com/metacubex/mihomo/adapter/provider"
	clashHttp "github.com/metacubex/mihomo/component/http"
	"github.com/metacubex/mihomo/config"
	RB "github.com/metacubex/mihomo/rules/bundle"
)

// Parsing temporarily applies a profile's general settings to the whole core,
// so concurrent fetches have to verify one at a time.
var verifyLock sync.Mutex

type Status struct {
	Action            string   `json:"action"`
	Args              []string `json:"args"`
	Progress          int      `json:"progress"`
	MaxProgress       int      `json:"max"`
	SubUpload         *int64   `json:"subUpload,omitempty"`
	SubDownload       *int64   `json:"subDownload,omitempty"`
	SubTotal          *int64   `json:"subTotal,omitempty"`
	SubExpire         *int64   `json:"subExpire,omitempty"`
	SubUpdateInterval *int64   `json:"subUpdateInterval,omitempty"`
}

type fetchHeader struct {
	SubscriptionUserInfo  string
	ProfileUpdateInterval string
}

func openUrl(ctx context.Context, url string) (io.ReadCloser, fetchHeader, error) {
	response, err := clashHttp.HttpRequest(ctx, url, http.MethodGet, http.Header{"User-Agent": {"ClashMetaForAndroid/" + app.VersionName()}}, nil)

	if err != nil {
		return nil, fetchHeader{}, err
	}

	if response.StatusCode < 200 || response.StatusCode > 299 {
		_ = response.Body.Close()

		return nil, fetchHeader{}, fmt.Errorf("fetch %s: %s", url, response.Status)
	}

	return response.Body, fetchHeader{
		SubscriptionUserInfo:  response.Header.Get("subscription-userinfo"),
		ProfileUpdateInterval: response.Header.Get("profile-update-interval"),
	}, nil
}

func openContent(url string) (io.ReadCloser, error) {
	return app.OpenContent(url)
}

// fetch downloads url to file. The file is replaced only after a complete
// download; requireContent also keeps it when the download is empty.
func fetch(url *U.URL, file string, requireContent bool) (fetchHeader, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()

	var reader io.ReadCloser
	var header fetchHeader
	var err error

	switch url.Scheme {
	case "http", "https":
		reader, header, err = openUrl(ctx, url.String())
	case "content":
		reader, err = openContent(url.String())
	default:
		err = fmt.Errorf("unsupported scheme %s of %s", url.Scheme, url)
	}

	if err != nil {
		return fetchHeader{}, err
	}

	defer reader.Close()

	return header, writeFile(file, reader, requireContent)
}

var errEmptyContent = errors.New("empty content")

// writeFile replaces file with the content of reader once it is read
// completely, so a failed download keeps the previous file.
func writeFile(file string, reader io.Reader, requireContent bool) error {
	_ = os.MkdirAll(filepath.Dir(file), 0700)

	temp := file + ".tmp"

	f, err := os.OpenFile(temp, os.O_WRONLY|os.O_TRUNC|os.O_CREATE, 0600)
	if err != nil {
		return err
	}

	n, err := io.Copy(f, reader)
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err == nil && requireContent && n == 0 {
		err = errEmptyContent
	}
	if err != nil {
		_ = os.Remove(temp)

		return err
	}

	return os.Rename(temp, file)
}

func parseProfileUpdateInterval(value string) (int64, bool) {
	hours, err := strconv.ParseInt(strings.TrimSpace(value), 10, 64)
	if err != nil {
		return 0, false
	}

	if hours <= 0 {
		return 0, true
	}

	interval := time.Duration(hours) * time.Hour
	if interval < 15*time.Minute {
		interval = 15 * time.Minute
	}

	return int64(interval / time.Millisecond), true
}

func reportSubscriptionInfo(header fetchHeader, reportStatus func(string)) {
	userinfo := header.SubscriptionUserInfo
	updateIntervalHeader := header.ProfileUpdateInterval
	if userinfo == "" && updateIntervalHeader == "" {
		return
	}

	status := Status{
		Action:      "SubscriptionInfo",
		Args:        []string{},
		Progress:    -1,
		MaxProgress: -1,
	}

	if userinfo != "" {
		info := provider.NewSubscriptionInfo(userinfo)
		expire := info.Expire * 1000
		status.SubUpload = &info.Upload
		status.SubDownload = &info.Download
		status.SubTotal = &info.Total
		status.SubExpire = &expire
	}

	if interval, ok := parseProfileUpdateInterval(updateIntervalHeader); ok {
		status.SubUpdateInterval = &interval
	}

	bytes, _ := json.Marshal(&status)
	reportStatus(string(bytes))
}

func verify(rawCfg *config.RawConfig) error {
	verifyLock.Lock()
	defer verifyLock.Unlock()

	cfg, err := Parse(rawCfg)
	if err != nil {
		return err
	}

	destroyProviders(cfg)

	return nil
}

// providerFetchConcurrency limits the providers downloaded at the same time.
const providerFetchConcurrency = 4

// fetchProviders downloads the content of the profile's providers. Missing
// content is always downloaded, existing content only when forced, i.e. on
// updates, so providers of a profile that never runs do not stay outdated.
// Failures keep the existing content; the core retries when loading.
func fetchProviders(rawCfg *config.RawConfig, force bool, reportStatus func(string)) {
	var (
		reportLock sync.Mutex
		started    int
		group      sync.WaitGroup
	)

	total := len(rawCfg.ProxyProvider) + len(rawCfg.RuleProvider)
	slots := make(chan struct{}, providerFetchConcurrency)

	forEachProviders(rawCfg, func(_ int, _ int, name string, provider map[string]any, prefix string) {
		group.Add(1)
		slots <- struct{}{}

		go func() {
			defer func() {
				<-slots
				group.Done()
			}()

			reportLock.Lock()
			bytes, _ := json.Marshal(&Status{
				Action:      "FetchProviders",
				Args:        []string{name},
				Progress:    started,
				MaxProgress: total,
			})
			started++
			reportStatus(string(bytes))
			reportLock.Unlock()

			fetchProvider(provider, prefix, force)
		}()
	})

	group.Wait()
}

func fetchProvider(provider map[string]any, prefix string, force bool) {
	us, _ := provider["url"].(string)
	ps, _ := provider["path"].(string)

	if us == "" || ps == "" {
		return
	}

	_, statErr := os.Stat(ps)
	exists := statErr == nil

	if exists && !force {
		return
	}

	url, err := U.Parse(us)
	if err != nil {
		return
	}

	if !exists && prefix == RULES {
		if pib, _ := provider["path-in-bundle"].(string); pib != "" {
			// actually, we don't need to extract the file here; the core will do it.
			// however, due to historical reasons, CMFA fetches provider content when loading profile,
			// so we maintain consistency with the old behavior.
			if file, err := RB.Open(pib); err == nil {
				err := writeFile(ps, file, true)
				_ = file.Close()

				if err == nil {
					return
				}
			}
		}
	}

	_, _ = fetch(url, ps, true)
}

func FetchAndValid(
	path string,
	url string,
	secretKey string,
	force bool,
	reportStatus func(string),
) error {
	configPath := P.Join(path, "config.yaml")

	if _, err := os.Stat(configPath); os.IsNotExist(err) || force {
		url, err := U.Parse(url)
		if err != nil {
			return err
		}

		bytes, _ := json.Marshal(&Status{
			Action:      "FetchConfiguration",
			Args:        []string{url.Host},
			Progress:    -1,
			MaxProgress: -1,
		})

		reportStatus(string(bytes))

		header, err := fetch(url, configPath, false)
		if err != nil {
			return err
		}

		reportSubscriptionInfo(header, reportStatus)
	}

	defer runtime.GC()

	rawCfg, err := UnmarshalAndPatch(path, secretKey)
	if err != nil {
		return err
	}

	fetchProviders(rawCfg, force, reportStatus)

	bytes, _ := json.Marshal(&Status{
		Action:      "Verifying",
		Args:        []string{},
		Progress:    0xffff,
		MaxProgress: 0xffff,
	})

	reportStatus(string(bytes))

	return verify(rawCfg)
}
