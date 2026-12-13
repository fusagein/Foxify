// Builds the Android core bridge (libbox AAR) from a sing-box source tree.
//
// Why this exists: the published libbox stops at 1.14.2, whose http outbound can only
// speak HTTP/1.1 CONNECT. The Foxify core — the build the working Windows client bundles,
// which speaks HTTP/2 to Mozilla's MASQUE edges with a rotating bearer token — is not
// published as an AAR anywhere. CI therefore compiles it from the source archive attached
// to the `core-v1` release.
//
// Usage on a runner with Go, the Android SDK and the NDK:
//
//   go run ./android/build-libbox.go -source <sing-box tree> -out <libs dir>
//
// It is deliberately a program rather than a shell script so the bind step can print a
// readable error when the tree's libbox API has drifted from the Kotlin that implements
// PlatformInterface.
package main

import (
	"flag"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
)

func main() {
	source := flag.String("source", "", "path to the sing-box source tree")
	out := flag.String("out", "", "directory to write libbox.aar into")
	abis := flag.String("abis", "arm64-v8a,x86_64", "comma separated ABI list")
	apiLevel := flag.Int("api", 23, "minimum Android API for the bind")
	flag.Parse()

	if *source == "" || *out == "" {
		fail("both -source and -out are required")
	}

	targets := []struct{ abi, gomobileTarget string }{
		{"arm64-v8a", "android/arm64"},
		{"armeabi-v7a", "android/arm"},
		{"x86_64", "android/amd64"},
		{"x86", "android/386"},
	}
	wanted := map[string]bool{}
	for _, abi := range strings.Split(*abis, ",") {
		wanted[strings.TrimSpace(abi)] = true
	}
	var targetList []string
	for _, t := range targets {
		if wanted[t.abi] {
			targetList = append(targetList, t.gomobileTarget)
		}
	}
	if len(targetList) == 0 {
		fail("no usable ABI in %q", *abis)
	}

	// gomobile resolves -o against the directory it runs in, which is the source tree, not
	// the repository. An absolute path is the only way the AAR lands where the build
	// expects it.
	outDir, err := filepath.Abs(*out)
	if err != nil {
		fail("resolve %s: %v", *out, err)
	}
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		fail("create %s: %v", outDir, err)
	}

	// gomobile bind needs the package path of libbox, from inside its own module.
	libboxDir := filepath.Join(*source, "experimental", "libbox")
	if _, err := os.Stat(libboxDir); err != nil {
		fail("%s is not a sing-box tree (no experimental/libbox)", *source)
	}

	gomobile, err := exec.LookPath("gomobile")
	if err != nil {
		fail("gomobile is not on PATH; install it with `go install golang.org/x/mobile/cmd/gomobile@latest`")
	}

	// gomobile bind refuses to work unless the module it is pointed at already requires
	// golang.org/x/mobile: "gomobile bind requires golang.org/x/mobile in the current
	// module". The source archive is a scratch copy, so adding the requirement here is
	// the right place for it — one precondition, guaranteed by the tool that needs it.
	ensure := exec.Command("go", "get", "golang.org/x/mobile/bind")
	ensure.Dir = *source
	ensure.Stdout = os.Stdout
	ensure.Stderr = os.Stderr
	if err := ensure.Run(); err != nil {
		fail("could not add golang.org/x/mobile to the module: %v", err)
	}

	tags := []string{
		// os.checkPidfdOnce is reached through a //go:linkname in the tree's dependencies;
		// Go 1.23 and later reject that reference in a c-shared link unless the check is
		// turned off, and the message ("invalid reference to os.checkPidfdOnce") does not
		// mention the flag.
		"-ldflags", "-checklinkname=0",
		"-tags", "with_gvisor,with_quic,with_wireguard,with_utls",
	}
	args := []string{
		"bind",
		// The published AAR exposes io.nekohasekai.libbox.Libbox, and the Kotlin must not
		// have to know which core it is packed with.
		//
		// gomobile appends the bound Go package's own name to -javapkg, so the value is
		// the *parent*: -javapkg io.nekohasekai plus ./experimental/libbox yields
		// io.nekohasekai.libbox. Passing the full name produces io.nekohasekai.libbox.libbox
		// (and the flag itself is -javapkg; -java_package is not defined).
		//
		// The package must stay experimental/libbox: the top-level libbox package exports
		// nothing bindable ("no exported names in the package").
		"-javapkg", "io.nekohasekai",
		// Without -v gomobile reports "exit status 1" and swallows the compiler's own
		// message, which is the only thing worth reading when a bind fails.
		"-v",
		"-target=" + strings.Join(targetList, ","),
		"-androidapi", fmt.Sprint(*apiLevel),
		"-o", filepath.Join(outDir, "libbox.aar"),
	}
	args = append(args, tags...)
	args = append(args, "./experimental/libbox")

	cmd := exec.Command(gomobile, args...)
	cmd.Dir = *source
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	// gomobile shells out to the NDK toolchain; these must be visible to it.
	cmd.Env = os.Environ()
	fmt.Printf("gomobile %s (host %s/%s)\n", strings.Join(args, " "), runtime.GOOS, runtime.GOARCH)
	if err := cmd.Run(); err != nil {
		fail("gomobile bind failed: %v\n\nIf this is an API mismatch, the tree's PlatformInterface "+
			"has changed and android/app/.../engine/Platform.kt must implement the new methods "+
			"before the AAR is usable.", err)
	}

	aar := filepath.Join(outDir, "libbox.aar")
	info, err := os.Stat(aar)
	if err != nil {
		fail("libbox.aar was reported built but is missing: %v", err)
	}
	// A bind that silently produced a stub is worse than a failure: refuse anything small.
	if info.Size() < 20*1024*1024 {
		fail("libbox.aar is only %d bytes; the bind produced a stub, not the core", info.Size())
	}
	fmt.Printf("libbox.aar: %d bytes in %s\n", info.Size(), outDir)
}

func fail(format string, args ...any) {
	fmt.Fprintf(os.Stderr, "error: "+format+"\n", args...)
	os.Exit(1)
}
