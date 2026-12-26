//! The PC's side: takes what a phone says to the PC program.

use std::{
    collections::HashMap,
    io,
    net::{Ipv4Addr, SocketAddr, SocketAddrV4},
    sync::Arc,
    time::{Duration, Instant},
};

use iroh::endpoint::Connection;
use tokio::net::{TcpSocket, TcpStream, UdpSocket};

use crate::{
    Path,
    carry::{SOCKET, Way},
};

/// Everything that comes from outside arrives from this address, so that the program can tell it from the Wi-Fi and from itself.
const FROM: SocketAddrV4 = SocketAddrV4::new(Ipv4Addr::new(127, 0, 0, 2), 0);
/// A phone uses one or two at a time.
const MOST_SOCKETS: usize = 8;

pub async fn carry(connection: Connection, target: SocketAddr, tell: impl Fn(Path)) {
    let way = Way::new(connection);
    tokio::select! {
        _ = streams(&way, target) => {}
        _ = packets(&way, target) => {}
        _ = watch(&way.connection, tell) => {}
        _ = way.connection.closed() => {}
    }
}

async fn streams(way: &Arc<Way>, target: SocketAddr) {
    while let Ok((send, receive)) = way.connection.accept_bi().await {
        let way = way.clone();
        tokio::spawn(async move {
            // the program may just be starting again. The phone hears that nobody is there, and asks again
            if let Ok(line) = reach(target).await {
                way.stream(line, send, receive).await;
            }
        });
    }
}

async fn reach(target: SocketAddr) -> io::Result<TcpStream> {
    let socket = TcpSocket::new_v4()?;
    socket.bind(FROM.into())?;
    socket.set_recv_buffer_size(SOCKET)?;
    socket.connect(target).await
}

struct Socket {
    socket: Arc<UdpSocket>,
    used: Instant,
    listener: tokio::task::JoinHandle<()>,
}

impl Drop for Socket {
    fn drop(&mut self) {
        self.listener.abort();
    }
}

async fn packets(way: &Arc<Way>, target: SocketAddr) {
    let mut sockets: HashMap<u16, Socket> = HashMap::new();
    while let Some((number, content)) = way.next_packet().await {
        if !sockets.contains_key(&number) {
            if sockets.len() >= MOST_SOCKETS
                && let Some(oldest) = sockets.iter().min_by_key(|(_, s)| s.used).map(|(n, _)| *n)
            {
                sockets.remove(&oldest);
            }
            let Ok(socket) = open(target).await else { continue };
            let socket = Arc::new(socket);
            let listener = tokio::spawn(answers(way.clone(), number, socket.clone()));
            sockets.insert(number, Socket { socket, used: Instant::now(), listener });
        }
        if let Some(socket) = sockets.get_mut(&number) {
            socket.used = Instant::now();
            let _ = socket.socket.try_send(&content);
        }
    }
}

async fn open(target: SocketAddr) -> io::Result<UdpSocket> {
    let socket = UdpSocket::bind(FROM).await?;
    socket.connect(target).await?;
    Ok(socket)
}

async fn answers(way: Arc<Way>, number: u16, socket: Arc<UdpSocket>) {
    let mut packet = [0; 2048];
    loop {
        match socket.recv(&mut packet).await {
            Ok(length) => way.packet(number, &packet[..length]),
            // nobody listens at the moment
            Err(_) => tokio::time::sleep(Duration::from_millis(100)).await,
        }
    }
}

/// Says how it runs as soon as that is known, and again whenever it runs another way.
async fn watch(connection: &Connection, tell: impl Fn(Path)) {
    let mut told = None;
    loop {
        if let Some(path) = Path::of(connection)
            && told != Some(path.direct)
        {
            told = Some(path.direct);
            tell(path);
        }
        tokio::time::sleep(Duration::from_secs(1)).await;
    }
}
