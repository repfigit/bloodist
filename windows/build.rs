use std::env;
use std::path::PathBuf;
use std::process::Command;

fn main() {
    println!("cargo:rerun-if-changed=assets/app.rc");
    println!("cargo:rerun-if-changed=assets/app.ico");

    let target = env::var("TARGET").unwrap_or_default();
    if target.contains("windows-gnu") {
        let out_dir = PathBuf::from(env::var("OUT_DIR").unwrap());
        let res_obj = out_dir.join("app_res.o");
        let status = Command::new("x86_64-w64-mingw32-windres")
            .args(["assets/app.rc", "-O", "coff", "-o"])
            .arg(&res_obj)
            .status()
            .expect("failed to run x86_64-w64-mingw32-windres");
        assert!(status.success(), "windres failed");
        println!("cargo:rustc-link-arg={}", res_obj.display());
    }
}
