use futures_util::{SinkExt, StreamExt};
use std::time::Duration;
use tokio::net::TcpStream;
use tokio_tungstenite::{
    connect_async,
    tungstenite::{client::IntoClientRequest, Message},
    MaybeTlsStream, WebSocketStream,
};

type Ws = WebSocketStream<MaybeTlsStream<TcpStream>>;
const TOKEN: &str = "token-de-teste-bem-comprido-123";
const ID: &str = "0123456789abcdef0123456789abcdef";

async fn subir() -> String {
    let l = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let e = l.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(l, ajuda_servidor::rotas(TOKEN.into())).await });
    format!("ws://{e}")
}
async fn entrar(base: &str, papel: &str, token: &str) -> Result<Ws, String> {
    let mut r = format!("{base}/ws/{papel}/{ID}").into_client_request().unwrap();
    r.headers_mut().insert("Authorization", format!("Bearer {token}").parse().unwrap());
    connect_async(r).await.map(|x| x.0).map_err(|e| e.to_string())
}
async fn ler(ws: &mut Ws) -> Message {
    tokio::time::timeout(Duration::from_secs(3), ws.next()).await.expect("sem resposta").unwrap().unwrap()
}
async fn par(ws: &mut Ws) -> String {
    ler(ws).await.into_text().unwrap().to_string()
}

#[tokio::test]
async fn recusa_token_errado() {
    let b = subir().await;
    assert!(entrar(&b, "painel", "errado").await.unwrap_err().contains("401"));
}

async fn chegou(a: &mut Ws) -> u32 {
    let t = par(a).await;
    t.strip_prefix(r#"{"par":true,"n":"#).expect(&t).trim_end_matches('}').parse().unwrap()
}
fn para(n: u32, corpo: &[u8]) -> Message {
    Message::binary([&n.to_be_bytes()[..], corpo].concat())
}

#[tokio::test]
async fn dois_paineis_nao_se_misturam() {
    let b = subir().await;
    let mut a = entrar(&b, "aparelho", TOKEN).await.unwrap();
    let mut p1 = entrar(&b, "painel", TOKEN).await.unwrap();
    assert_eq!(par(&mut p1).await, r#"{"par":true}"#);
    let n1 = chegou(&mut a).await;
    let mut p2 = entrar(&b, "painel", TOKEN).await.unwrap();
    assert_eq!(par(&mut p2).await, r#"{"par":true}"#);
    let n2 = chegou(&mut a).await;
    assert_ne!(n1, n2);
    p2.send(Message::binary(vec![7])).await.unwrap();
    assert_eq!(ler(&mut a).await, para(n2, &[7]));
    a.send(para(n1, &[9; 300_000])).await.unwrap();
    a.send(para(n2, &[8])).await.unwrap();
    assert_eq!(ler(&mut p1).await.into_data().len(), 300_000);
    assert_eq!(ler(&mut p2).await.into_data().to_vec(), vec![8]);
    p1.close(None).await.unwrap();
    assert_eq!(par(&mut a).await, format!(r#"{{"par":false,"n":{n1}}}"#));
}

#[tokio::test]
async fn celular_que_volta_substitui_o_antigo() {
    let b = subir().await;
    let mut p = entrar(&b, "painel", TOKEN).await.unwrap();
    assert_eq!(par(&mut p).await, r#"{"par":false}"#);
    let mut a1 = entrar(&b, "aparelho", TOKEN).await.unwrap();
    let n = chegou(&mut a1).await;
    assert_eq!(par(&mut p).await, r#"{"par":true}"#);
    let mut a2 = entrar(&b, "aparelho", TOKEN).await.unwrap();
    match ler(&mut a1).await {
        Message::Close(Some(c)) => assert_eq!(u16::from(c.code), ajuda_servidor::FECHADO_SUBSTITUIDO),
        m => panic!("esperava fechamento, veio {m:?}"),
    }
    assert_eq!(chegou(&mut a2).await, n);
    assert_eq!(par(&mut p).await, r#"{"par":true}"#);
    p.send(Message::binary(vec![7])).await.unwrap();
    assert_eq!(ler(&mut a2).await, para(n, &[7]));
    a2.close(None).await.unwrap();
    assert_eq!(par(&mut p).await, r#"{"par":false}"#);
}
