/// Имя, которое Яндекс показывает в списке устройств аккаунта.
const APP_NAME: &str = "Яндекс Музыка RS";

fn main() {
    println!("cargo:rustc-env=APP_NAME={APP_NAME}");
    slint_build::compile("ui/app.slint").unwrap();
    build_dac();
}

fn build_dac() {
    println!("cargo:rerun-if-changed=build-dac.sh");
    println!("cargo:rerun-if-env-changed=ANDROID_NDK_HOME");
    println!("cargo:rerun-if-env-changed=AMPDAC_SRC");
    // Транспорт лежит вне крейта: без этих путей правка ampdac не попадает в APK.
    let src = std::env::var("AMPDAC_SRC")
        .unwrap_or_else(|_| "/home/peter/libampdac_18.10".to_string());
    println!("cargo:rerun-if-changed={src}/src/ampdac.cpp");
    println!("cargo:rerun-if-changed={src}/native");
    let out = std::path::PathBuf::from(std::env::var("OUT_DIR").unwrap()).join("dac");
    let status = std::process::Command::new("bash")
        .arg("build-dac.sh")
        .arg(&out)
        .status()
        .expect("запуск build-dac.sh");
    if !status.success() {
        panic!("сборка libampdac для Android не удалась");
    }
    println!("cargo:rustc-link-search=native={}", out.display());
    println!("cargo:rustc-link-lib=static=ampdac");
    println!("cargo:rustc-link-lib=static=usb-1.0");
    println!("cargo:rustc-link-lib=dylib=c++_shared");
    println!("cargo:rustc-link-lib=dylib=log");
}
