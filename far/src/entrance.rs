//! The phone's side: a port on the loopback address that leads to one PC.

use std::{
    collections::{BTreeSet, HashSet},
    net::{IpAddr, Ipv4Addr, SocketAddr},
    sync::{Arc, Mutex, Weak},
    time::Duration,
};

use iroh::{
    Endpoint, EndpointAddr, EndpointId, RelayUrl, TransportAddr,
    endpoint::Connection,
};
use tokio::{
    net::{TcpListener, TcpSocket, UdpSocket},
    sync::Notify,
    time::timeout,
};

use crate::{
    Failure, PROTOCOL, Path,
    carry::{SOCKET, Way},
    lock, trip,
};

const HERE: IpAddr = IpAddr::V4(Ipv4Addr::LOCALHOST);
/// The relay where the PC was the last time answers within this time. If not, all of them are asked.
const FIRST: Duration = Duration::from_secs(5);

pub struct Entrance {
    endpoint: Endpoint,
    pc: EndpointId,
    port: u16,
    /// The ports of our own sockets. Every app of the phone could knock here.
    known: Mutex<HashSet<u16>>,
    way: Mutex<Option<Arc<Way>>>,
    calling: tokio::sync::Mutex<()>,
    closed: Notify,
}

impl Entrance {
    pub(crate) async fn open(endpoint: Endpoint, pc: EndpointId) -> Result<Arc<Entrance>, Failure> {
        // one number for both, so that it looks like an address of the PC
        let mut tries = 0;
        let (listener, socket) = loop {
            let listener = TcpSocket::new_v4()?;
            // every connection that comes in has this from its listener
            listener.set_recv_buffer_size(SOCKET)?;
            listener.bind((HERE, 0).into())?;
            let listener = listener.listen(64)?;
            match UdpSocket::bind(listener.local_addr()?).await {
                Ok(socket) => break (listener, socket),
                Err(e) if tries > 20 => return Err(e.into()),
                Err(_) => tries += 1,
            }
        };
        let entrance = Arc::new(Entrance {
            endpoint,
            pc,
            port: listener.local_addr()?.port(),
            known: Mutex::default(),
            way: Mutex::default(),
            calling: Default::default(),
            closed: Notify::new(),
        });
        let socket = Arc::new(socket);
        let (weak, answers) = (Arc::downgrade(&entrance), socket.clone());
        let closing = entrance.clone();
        tokio::spawn(async move {
            tokio::select! {
                _ = closing.closed.notified() => {}
                _ = streams(weak.clone(), listener) => {}
                _ = packets(weak.clone(), socket) => {}
                _ = replies(weak, answers) => {}
            }
        });
        Ok(entrance)
    }

    pub fn port(&self) -> u16 {
        self.port
    }

    /// One of our own sockets wants to come in, or does not need to any more.
    pub fn allow(&self, port: u16, on: bool) {
        let mut known = lock(&self.known);
        if on { known.insert(port) } else { known.remove(&port) };
    }

    pub fn path(&self) -> Option<Path> {
        self.connected().and_then(|w| Path::of(&w.connection))
    }

    fn connected(&self) -> Option<Arc<Way>> {
        lock(&self.way).clone().filter(|w| w.connection.close_reason().is_none())
    }

    pub(crate) async fn call(&self, known: BTreeSet<RelayUrl>, all: BTreeSet<RelayUrl>, patience: Duration) -> Result<(), Failure> {
        let _one = self.calling.lock().await;
        if let Some(way) = self.connected() {
            if answers(&way.connection).await {
                return Ok(());
            }
            self.hang_up();
        }
        let ask = |relays: BTreeSet<RelayUrl>| {
            let address = EndpointAddr::from_parts(self.pc, relays.into_iter().map(TransportAddr::Relay));
            self.endpoint.connect(address, PROTOCOL)
        };
        let answer = async {
            if !known.is_empty() && known != all {
                if let Ok(Ok(connection)) = timeout(FIRST, ask(known)).await {
                    return Ok(connection);
                }
            }
            ask(all).await
        };
        let connection = timeout(patience, answer).await.map_err(|_| "no answer")??;
        // the PC has the last word on who may come in, and says it at once
        if let Ok(reason) = timeout(trip(&connection) + Duration::from_millis(50), connection.closed()).await {
            return Err(reason.into());
        }
        *lock(&self.way) = Some(Way::new(connection));
        Ok(())
    }

    /// The connection is of no use any more, even if it does not know that yet. The next call makes a new one.
    pub fn hang_up(&self) {
        if let Some(way) = lock(&self.way).take() {
            way.connection.close(0u32.into(), b"over");
        }
    }

    pub(crate) fn close(&self) {
        self.hang_up();
        self.closed.notify_one();
    }
}

/// A connection from before may have died with the network it was in, and only finds out after a while. This says a word that means
/// nothing, and waits for the other side to have it.
async fn answers(connection: &Connection) -> bool {
    let asked = async {
        let mut send = connection.open_uni().await.ok()?;
        send.write_all(&[0]).await.ok()?;
        send.finish().ok()?;
        send.stopped().await.ok()
    };
    timeout(Duration::from_millis(1500) + trip(connection).min(Duration::from_millis(500)) * 3, asked).await.is_ok_and(|said| said.is_some())
}

async fn streams(entrance: Weak<Entrance>, listener: TcpListener) {
    loop {
        let Ok((line, from)) = listener.accept().await else {
            tokio::time::sleep(Duration::from_millis(100)).await;
            continue;
        };
        let Some(entrance) = entrance.upgrade() else { return };
        if !lock(&entrance.known).contains(&from.port()) {
            continue;
        }
        let Some(way) = entrance.connected() else { continue };
        tokio::spawn(async move {
            if let Ok((send, receive)) = way.connection.open_bi().await {
                way.stream(line, send, receive).await;
            }
        });
    }
}

async fn packets(entrance: Weak<Entrance>, socket: Arc<UdpSocket>) {
    let mut packet = [0; 2048];
    loop {
        // an error only says that somebody who has got a packet is gone
        let Ok((length, from)) = socket.recv_from(&mut packet).await else { continue };
        let Some(entrance) = entrance.upgrade() else { return };
        if !lock(&entrance.known).contains(&from.port()) {
            continue;
        }
        if let Some(way) = entrance.connected() {
            way.packet(from.port(), &packet[..length]);
        }
    }
}

/// What the PC says to our sockets.
async fn replies(entrance: Weak<Entrance>, socket: Arc<UdpSocket>) {
    loop {
        let Some(way) = entrance.upgrade().map(|e| e.connected()) else { return };
        let Some(way) = way else {
            tokio::time::sleep(Duration::from_millis(50)).await;
            continue;
        };
        while let Some((port, content)) = way.next_packet().await {
            let _ = socket.send_to(&content, SocketAddr::new(HERE, port)).await;
        }
    }
}
