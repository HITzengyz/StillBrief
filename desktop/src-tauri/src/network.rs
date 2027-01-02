use crate::book::{now, Result};
use base64::{
    engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD},
    Engine,
};
use reqwest::{Client, Url};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    net::{TcpStream, ToSocketAddrs},
    time::Duration,
};

const BAD: &str = "配对信息有误";
const ERROR: &str = "连接失败，请检查网络和服务器地址";
const CERT: &str = "服务器证书不匹配";
const UPDATE: &str = "请更新同步服务";
const TTL: i64 = 600;
fn origin(s: &str) -> Result<Url> {
    let u = Url::parse(s).map_err(|_| BAD)?;
    if u.scheme() != "https" || u.origin().ascii_serialization() != s || u.port() == Some(0) {
        return Err(BAD);
    }
    Ok(u)
}
fn code_char(c: u8) -> bool {
    c.is_ascii_alphanumeric() || c == b'_' || c == b'-'
}
fn fingerprint(der: &[u8]) -> String {
    format!("{:x}", Sha256::digest(der))
}
fn pem_pin(pem: &str) -> Result<String> {
    let cert = native_tls::Certificate::from_pem(pem.as_bytes()).map_err(|_| CERT)?;
    Ok(fingerprint(&cert.to_der().map_err(|_| CERT)?))
}
#[derive(Clone, PartialEq, Serialize, Deserialize)]
pub struct Profile {
    pub url: String,
    token: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    certificate: Option<String>,
}
impl Profile {
    pub fn parse(bytes: &[u8]) -> Result<Self> {
        if bytes.len() > 32768 {
            return Err(BAD);
        }
        let p: Profile = serde_json::from_slice(bytes).map_err(|_| BAD)?;
        origin(&p.url)?;
        if !(40..=64).contains(&p.token.len()) || !p.token.bytes().all(code_char) {
            return Err(BAD);
        }
        if let Some(pem) = &p.certificate {
            pem_pin(pem)?;
        }
        Ok(p)
    }
}
#[derive(Clone)]
pub struct Server {
    pub profile: Profile,
    client: Client,
}
pub struct Response {
    pub status: u16,
    pub data: Value,
    pub tag: Option<String>,
}
impl Server {
    pub fn new(profile: Profile) -> Result<Self> {
        let mut builder = Client::builder()
            .https_only(true)
            .redirect(reqwest::redirect::Policy::none())
            .no_proxy()
            .timeout(Duration::from_secs(12));
        if let Some(pem) = &profile.certificate {
            let root = reqwest::Certificate::from_pem(pem.as_bytes()).map_err(|_| CERT)?;
            builder = builder
                .tls_built_in_root_certs(false)
                .add_root_certificate(root);
        }
        Ok(Self {
            profile,
            client: builder.build().map_err(|_| ERROR)?,
        })
    }
    pub async fn request(
        &self,
        route: &str,
        body: Option<Value>,
        tag: Option<&str>,
    ) -> Result<Response> {
        let claim = route == "pair/claim";
        let url = format!("{}/api/{route}", self.profile.url);
        let mut r = if let Some(b) = body {
            self.client.post(url).json(&b)
        } else {
            self.client.get(url)
        };
        if !claim {
            r = r.bearer_auth(&self.profile.token)
        }
        if let Some(t) = tag {
            if route.starts_with("relay") || route == "briefs" {
                r = r.timeout(Duration::from_secs(36));
            }
            r = r.header("If-None-Match", t)
        }
        let mut res = r.send().await.map_err(|_| ERROR)?;
        let status = res.status().as_u16();
        match status {
            304 => {
                return Ok(Response {
                    status,
                    data: Value::Null,
                    tag: None,
                })
            }
            200 | 409 => (),
            401 => return Err("配对已失效"),
            410 if claim => return Err("链接已使用或失效，请重新生成"),
            404 => return Err(UPDATE),
            _ => return Err(ERROR),
        }
        let tag = res
            .headers()
            .get("etag")
            .and_then(|s| s.to_str().ok())
            .map(str::to_owned);
        let mut bytes = vec![];
        while let Some(chunk) = res.chunk().await.map_err(|_| ERROR)? {
            if bytes.len() + chunk.len() > if claim { 16384 } else { 8 * 1024 * 1024 } {
                return Err("同步数据过大");
            }
            bytes.extend_from_slice(&chunk);
        }
        Ok(Response {
            status,
            data: serde_json::from_slice(&bytes).map_err(|_| "同步数据格式异常")?,
            tag,
        })
    }
}

#[derive(Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct Ticket {
    pub url: String,
    code: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    sha256: Option<String>,
}
impl Ticket {
    pub fn parse(text: &str) -> Result<Self> {
        let payload = text
            .trim()
            .strip_prefix("stillbrief://pair")
            .and_then(|s| s.strip_prefix('#').or_else(|| s.strip_prefix("/#")))
            .ok_or(BAD)?;
        if payload.len() > 1366 {
            return Err(BAD);
        }
        let data = URL_SAFE_NO_PAD.decode(payload).map_err(|_| BAD)?;
        let t: Self = serde_json::from_slice(&data).map_err(|_| BAD)?;
        origin(&t.url)?;
        if t.code.len() != 43
            || !t.code.bytes().all(code_char)
            || t.sha256.as_ref().is_some_and(|s| {
                s.len() != 64
                    || !s
                        .bytes()
                        .all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase())
            })
        {
            return Err(BAD);
        }
        Ok(t)
    }
    pub async fn claim(self) -> Result<Profile> {
        let certificate = if let Some(pin) = self.sha256.clone() {
            let url = origin(&self.url)?;
            Some(
                tokio::task::spawn_blocking(move || public_leaf(url, &pin))
                    .await
                    .map_err(|_| ERROR)??,
            )
        } else {
            None
        };
        let temporary = Server::new(Profile {
            url: self.url.clone(),
            token: String::new(),
            certificate,
        })?;
        let r = temporary
            .request("pair/claim", Some(json!({"code":self.code})), None)
            .await?;
        let p = Profile::parse(&serde_json::to_vec(&r.data).map_err(|_| BAD)?)?;
        if r.status != 200
            || p.url != self.url
            || p.certificate.as_deref().map(pem_pin).transpose()? != self.sha256
        {
            return Err(CERT);
        }
        Ok(p)
    }
}
// IP deployments use a self-signed leaf. This connection retrieves only its
// public DER bytes; no HTTP request, token or ticket is sent. The actual claim
// uses a fresh, hostname-checked TLS session rooted at the exact matching leaf.
fn public_leaf(url: Url, pin: &str) -> Result<String> {
    let timeout = Duration::from_secs(7);
    let host = url.host_str().ok_or(BAD)?;
    let addr = (host, url.port_or_known_default().ok_or(BAD)?)
        .to_socket_addrs()
        .map_err(|_| ERROR)?
        .next()
        .ok_or(ERROR)?;
    let tcp = TcpStream::connect_timeout(&addr, timeout).map_err(|_| ERROR)?;
    tcp.set_read_timeout(Some(timeout)).map_err(|_| ERROR)?;
    tcp.set_write_timeout(Some(timeout)).map_err(|_| ERROR)?;
    let probe = native_tls::TlsConnector::builder()
        .danger_accept_invalid_certs(true)
        .build()
        .map_err(|_| CERT)?
        .connect(host, tcp)
        .map_err(|_| CERT)?;
    let der = probe
        .peer_certificate()
        .map_err(|_| CERT)?
        .ok_or(CERT)?
        .to_der()
        .map_err(|_| CERT)?;
    if fingerprint(&der) != pin {
        return Err(CERT);
    }
    Ok(format!(
        "-----BEGIN CERTIFICATE-----\n{}\n-----END CERTIFICATE-----\n",
        STANDARD.encode(der)
    ))
}
#[derive(Clone)]
pub struct Invitation {
    server: Server,
    code: String,
    pub link: String,
    pub expires: i64,
    pub copied: bool,
}
impl Invitation {
    pub async fn issue(server: Server) -> Result<(Self, Value)> {
        let expires = now() + TTL * 1000;
        let data = server
            .request("pair", Some(json!({"action":"issue","ttl":TTL})), None)
            .await?
            .data;
        let code = data["code"].as_str().ok_or(UPDATE)?.to_owned();
        if code.len() != 43 || !code.bytes().all(code_char) || data["ttl"] != TTL {
            return Err(UPDATE);
        }
        let ticket = Ticket {
            url: server.profile.url.clone(),
            code: code.clone(),
            sha256: server
                .profile
                .certificate
                .as_deref()
                .map(pem_pin)
                .transpose()?,
        };
        let body = serde_json::to_string(&ticket).map_err(|_| BAD)?;
        let qr = qrcode::QrCode::new(format!("stillbrief:pair:1:{body}")).map_err(|_| BAD)?;
        let pixels: Vec<Vec<bool>> = qr
            .to_colors()
            .chunks(qr.width())
            .map(|row| row.iter().map(|c| *c == qrcode::Color::Dark).collect())
            .collect();
        let link = format!("stillbrief://pair#{}", URL_SAFE_NO_PAD.encode(body));
        Ok((
            Self {
                server,
                code,
                link,
                expires,
                copied: false,
            },
            json!({"pixels":pixels,"expires":expires}),
        ))
    }
    pub async fn action(&self, action: &str) -> Result<String> {
        let r = self
            .server
            .request(
                "pair",
                Some(json!({"action":action,"code":self.code})),
                None,
            )
            .await?;
        Ok(r.data["state"].as_str().ok_or(ERROR)?.to_owned())
    }
}
