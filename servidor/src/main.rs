#[tokio::main]
async fn main() {
    let token = std::env::var("AJUDA_TOKEN").unwrap_or_default();
    if token.len() < 24 {
        eprintln!("Defina AJUDA_TOKEN com pelo menos 24 caracteres.");
        std::process::exit(1);
    }
    let endereco = std::env::var("AJUDA_ENDERECO").unwrap_or_else(|_| "0.0.0.0:8787".into());
    let porta = tokio::net::TcpListener::bind(&endereco).await.expect("porta ocupada");
    println!("Servidor de encontro em {endereco}");
    axum::serve(porta, ajuda_servidor::rotas(token))
        .with_graceful_shutdown(async {
            let _ = tokio::signal::ctrl_c().await;
        })
        .await
        .unwrap();
}
