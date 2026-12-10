fn main() {
    println!("cargo:rerun-if-changed=assets/mic-bridge.rc");
    println!("cargo:rerun-if-changed=assets/mic-bridge.ico");
    // Ícone e informações de versão do .exe (o .ico é gerado por `cargo run --example gen_ico`).
    if std::path::Path::new("assets/mic-bridge.ico").exists() {
        embed_resource::compile("assets/mic-bridge.rc", embed_resource::NONE)
            .manifest_optional()
            .unwrap();
    }
}
