//! What the PC program starts while phones may come from outside. They talk in lines:
//!
//! ```text
//! program: secret HEX [relays]     the first line
//!          allow ID ID             the phones that may come in, always all of them
//!          changed                 the network is another one
//! this:    id HEX
//!          relay URL               where phones find it from now on
//!          offline [why]
//!          phone ID direct 23      or relay, and how many milliseconds there and back
//!          phone ID gone
//! ```
//!
//! It ends when the program closes the line. "call ID RELAY" is the other side, for tests without a phone: it opens an entrance, says
//! "entrance PORT", and lets everybody in who then writes "socket PORT".

use std::{io::Write, sync::Arc, time::Duration};

use symbolon_far::{Failure, Far, Path};
use tokio::io::{AsyncBufReadExt, BufReader};

fn say(line: String) {
    let mut out = std::io::stdout().lock();
    // without anybody who listens, the end of the input comes at the same time
    let _ = writeln!(out, "{line}").and_then(|_| out.flush());
}

fn parse_secret(hex: &str) -> Option<[u8; 32]> {
    let bytes: Vec<u8> = (0..hex.len()).step_by(2).map(|at| u8::from_str_radix(hex.get(at..at + 2)?, 16).ok()).collect::<Option<_>>()?;
    bytes.try_into().ok()
}

fn describe(path: Path) -> String {
    format!("{} {}", if path.direct { "direct" } else { "relay" }, path.trip.as_millis())
}

#[tokio::main(worker_threads = 2)]
async fn main() -> Result<(), Failure> {
    let port = std::env::args().nth(1).and_then(|port| port.parse().ok()).ok_or("The port of the program is missing")?;
    let mut lines = BufReader::new(tokio::io::stdin()).lines();
    let first = lines.next_line().await?.unwrap_or_default();
    let (secret, relays) = first.strip_prefix("secret ").map(|rest| rest.split_once(' ').unwrap_or((rest, ""))).ok_or("The secret is missing")?;
    let far = Far::start(&parse_secret(secret).ok_or("The secret is damaged")?, relays).await?;
    say(format!("id {}", far.id()));

    tokio::spawn(far.clone().serve(([127, 0, 0, 1], port).into(), |phone, path| say(format!("phone {phone} {}", path.map_or("gone".into(), describe)))));
    tokio::spawn(relay(far.clone()));
    let near = far.clone();
    tokio::spawn(async move { near.stay_near().await });

    let mut entrance = None;
    while let Some(line) = lines.next_line().await? {
        let (what, rest) = line.split_once(' ').unwrap_or((&line, ""));
        match what {
            "allow" => far.allow(rest),
            "changed" => far.changed().await,
            "call" => {
                let (pc, relay) = rest.split_once(' ').unwrap_or((rest, ""));
                let door = far.entrance(pc).await?;
                match far.call(pc, relay, Duration::from_secs(20)).await {
                    Ok(()) => say(format!("entrance {}", door.port())),
                    Err(e) => say(format!("failed {e:#}")),
                }
                entrance = Some(door);
            }
            "socket" => {
                if let (Some(door), Ok(port)) = (&entrance, rest.parse()) {
                    door.allow(port, true);
                    say(format!("ok {port}"));
                }
            }
            "path" => say(entrance.as_ref().and_then(|e| e.path()).map_or("path none".into(), |p| format!("path {} {}", describe(p), p.carried))),
            "hang-up" => entrance.iter().for_each(|e| e.hang_up()),
            _ => {}
        }
    }
    far.stop().await;
    Ok(())
}

/// Tells where phones find this PC. A relay that is only gone for a moment is not worth a word.
async fn relay(far: Arc<Far>) {
    let mut told = None;
    let mut missing = 0;
    loop {
        let now = far.relay();
        missing = if now.is_some() { 0 } else { missing + 1 };
        if (now.is_some() || missing == 10) && told.as_ref() != Some(&now) {
            say(match &now {
                Some(url) => format!("relay {url}"),
                None => format!("offline {}", far.trouble().unwrap_or_default().replace('\n', " ")),
            });
            told = Some(now);
        }
        tokio::time::sleep(Duration::from_secs(1)).await;
    }
}
