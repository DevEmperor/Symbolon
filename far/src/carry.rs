//! What the entrance and the exit have in common.

use std::{
    collections::HashMap,
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

use bytes::{Buf, BufMut, Bytes, BytesMut};
use iroh::endpoint::{Connection, RecvStream, SendDatagramError, SendStream};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
    sync::Notify,
    time::{timeout, timeout_at},
};

use crate::{Failure, lock, trip};

const PIECE: usize = 32 * 1024;
/// More than any packet of Symbolon.
const LARGEST: usize = 2048;
/// What the sockets on this side may keep, for the same reason as in [Pace].
pub const SOCKET: u32 = 64 * 1024;
/// No socket has this number. A packet with it says how far a stream has come.
const REPORT: u16 = 0;
/// So much, or so long, may pass until the next report.
const UNSAID: u64 = 64 * 1024;
const SILENCE: Duration = Duration::from_millis(50);

/// A connection between the two sides.
pub struct Way {
    pub connection: Connection,
    /// By the number of the stream.
    paces: Mutex<HashMap<u64, Arc<Pace>>>,
}

/// Sees to it that not much of a stream waits on a slow way. Otherwise a file counts as sent minutes before it is there, and whoever
/// waits for the answer gives up. On a quick way there has to be more, or it stands still between two answers.
///
/// QUIC has a window for that, but one size for all ways. So the other side reports how much it has passed on.
struct Pace {
    state: Mutex<Passed>,
    news: Notify,
}

struct Passed {
    /// All sizes are in bytes.
    total: u64,
    /// How much may be on its way.
    window: f64,
    /// The last measurement.
    since: Instant,
    from: u64,
}

impl Pace {
    const LEAST: f64 = 96.0 * 1024.0;
    const MOST: f64 = 4.0 * 1024.0 * 1024.0;

    fn new() -> Pace {
        Pace { state: Mutex::new(Passed { total: 0, window: Self::LEAST, since: Instant::now(), from: 0 }), news: Notify::new() }
    }

    fn may(&self, sent: u64) -> bool {
        let state = lock(&self.state);
        sent.saturating_sub(state.total) < state.window as u64
    }

    fn reported(&self, total: u64, trip: Duration) {
        let now = Instant::now();
        let mut state = lock(&self.state);
        if total <= state.total {
            return;
        }
        state.total = total;
        let time = now - state.since;
        if time >= trip.max(SILENCE) {
            // three times what fits on the way, so that it can grow, and a quarter of a second
            let wanted = (total - state.from) as f64 / time.as_secs_f64() * (3.0 * trip.as_secs_f64() + 0.25);
            state.window = wanted.max(state.window * 0.9).clamp(Self::LEAST, Self::MOST);
            (state.since, state.from) = (now, total);
        }
        drop(state);
        self.news.notify_one();
    }
}

impl Way {
    pub fn new(connection: Connection) -> Arc<Way> {
        Arc::new(Way { connection, paces: Mutex::default() })
    }

    /// Joins a TCP connection with a stream of the way, until both directions are at their end or one of them breaks.
    pub async fn stream(&self, mut line: TcpStream, mut send: SendStream, mut receive: RecvStream) {
        let _ = line.set_nodelay(true);
        let (id, pace) = (u64::from(send.id()), Arc::new(Pace::new()));
        lock(&self.paces).insert(id, pace.clone());
        let (mut from, mut to) = line.split();
        let there = async {
            let mut piece = vec![0; PIECE];
            let mut sent = 0;
            loop {
                match from.read(&mut piece).await? {
                    0 => break send.finish()?,
                    length => {
                        send.write_all(&piece[..length]).await?;
                        sent += length as u64;
                    }
                }
                while !pace.may(sent) {
                    // a report may get lost, and then the next piece makes the other side say it again
                    if timeout(Duration::from_millis(500) + trip(&self.connection) * 2, pace.news.notified()).await.is_err() {
                        break;
                    }
                }
            }
            Ok::<(), Failure>(())
        };
        let back = async {
            let (mut total, mut said, mut at) = (0, 0, tokio::time::Instant::now());
            loop {
                let piece = if total == said {
                    receive.read_chunk(PIECE).await?
                } else {
                    match timeout_at(at + SILENCE, receive.read_chunk(PIECE)).await {
                        Ok(piece) => piece?,
                        Err(_) => {
                            self.report(id, total);
                            (said, at) = (total, tokio::time::Instant::now());
                            continue;
                        }
                    }
                };
                let Some(piece) = piece else { break };
                to.write_all(&piece).await?;
                if total == said && at.elapsed() > SILENCE {
                    // the first one after a pause: soon more will follow
                    at = tokio::time::Instant::now();
                }
                total += piece.len() as u64;
                if total - said >= UNSAID {
                    self.report(id, total);
                    (said, at) = (total, tokio::time::Instant::now());
                }
            }
            to.shutdown().await?;
            Ok::<(), Failure>(())
        };
        let broken = tokio::try_join!(there, back).is_err();
        lock(&self.paces).remove(&id);
        if broken {
            // whoever still writes has to notice, just as if the cable was cut
            let _ = send.reset(1u32.into());
            let _ = receive.stop(1u32.into());
            #[allow(deprecated)] // only a warning about waiting, which 0 seconds do not
            let _ = line.set_linger(Some(Duration::ZERO));
        }
    }

    fn report(&self, stream: u64, total: u64) {
        let mut content = BytesMut::with_capacity(16);
        content.put_u64(stream);
        content.put_u64(total);
        self.packet(REPORT, &content);
    }

    /// A packet, with the number of the socket on the phone it belongs to. A lost one stays lost, just as in the Wi-Fi.
    pub fn packet(&self, socket: u16, content: &[u8]) {
        let mut data = BytesMut::with_capacity(2 + content.len());
        data.put_u16(socket);
        data.put_slice(content);
        let data = data.freeze();
        if let Err(SendDatagramError::TooLarge) = self.connection.send_datagram(data.clone()) {
            // the ways in the internet take less at once than the one at home
            let connection = self.connection.clone();
            tokio::spawn(async move {
                if let Ok(mut send) = connection.open_uni().await {
                    let _ = send.write_all(&data).await;
                    let _ = send.finish();
                }
            });
        }
    }

    /// The next packet that comes in one of the two ways, or None if the connection is over.
    pub async fn next_packet(&self) -> Option<(u16, Bytes)> {
        loop {
            let mut data: Bytes = tokio::select! {
                datagram = self.connection.read_datagram() => datagram.ok()?,
                large = self.connection.accept_uni() => match large.ok()?.read_to_end(LARGEST).await {
                    Ok(data) => data.into(),
                    Err(_) => continue,
                },
            };
            // a shorter one only wants to know whether somebody is there
            if data.len() < 2 {
                continue;
            }
            let socket = data.get_u16();
            if socket != REPORT {
                return Some((socket, data));
            }
            if data.len() == 16 {
                let (id, total) = (data.get_u64(), data.get_u64());
                if let Some(pace) = lock(&self.paces).get(&id) {
                    pace.reported(total, trip(&self.connection));
                }
            }
        }
    }
}
