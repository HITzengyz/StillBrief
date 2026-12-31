use std::{env, path::PathBuf, process::Command};

fn main() {
    if env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("macos") {
        let arch = match env::var("CARGO_CFG_TARGET_ARCH").unwrap().as_str() {
            "aarch64" => "arm64",
            "x86_64" => "x86_64",
            _ => panic!("unsupported macOS architecture"),
        };
        let out = PathBuf::from(env::var_os("OUT_DIR").unwrap()).join("StillBriefMac.o");
        let sdk = Command::new("xcrun")
            .args(["--sdk", "macosx", "--show-sdk-path"])
            .output()
            .unwrap();
        assert!(sdk.status.success(), "macOS SDK needed");
        let sdk = String::from_utf8(sdk.stdout).unwrap();
        let sdk = sdk.trim();
        println!("cargo:rerun-if-changed=macos");
        // Only the host bridge is linked into the application. WidgetKit has its own @main.
        let status = Command::new("xcrun")
            .args([
                "swiftc",
                "-parse-as-library",
                "-whole-module-optimization",
                "-O",
                "-sdk",
                sdk,
                "-target",
                &format!("{arch}-apple-macosx14.5"),
                "-module-name",
                "StillBriefMac",
                "-emit-object",
                "macos/Surface.swift",
                "macos/Native.swift",
                "-o",
            ])
            .arg(&out)
            .status()
            .unwrap();
        assert!(status.success(), "Cannot build macOS controls");
        println!("cargo:rustc-link-arg={}", out.display());
        println!("cargo:rustc-link-search=native={sdk}/usr/lib/swift");
        println!("cargo:rustc-link-arg=-Wl,-rpath,/usr/lib/swift");
    }
    tauri_build::build()
}
