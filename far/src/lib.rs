//! The way between a phone and a PC that are not in the same network, built on iroh.
//!
//! Both sides know the public key of the other one: they have told each other at home, over the connection that pairing has made. The
//! phone calls the PC by that key. A relay introduces them, and carries everything if no direct way can be found. What Symbolon says is
//! encrypted twice then: by Symbolon as always, and by iroh.
//!
//! Nothing of Symbolon's own protocol is known here. The phone finds an [entrance](Far::entrance) on its own loopback address, and what
//! goes in there comes out at the [exit](Far::serve) of the PC, where the PC program listens for the Wi-Fi as well.

mod calm;
mod carry;
mod entrance;
mod exit;
mod names;

#[cfg(target_os = "android")]
mod android;

use std::{
    collections::{BTreeSet, HashMap, HashSet},
    net::SocketAddr,
    sync::{Arc, Mutex, MutexGuard},
    time::{Duration, Instant},
};

use entrance::Entrance;
use iroh::{
    Endpoint, EndpointId, RelayConfig, RelayMode, RelayUrl, SecretKey, Watcher,
    endpoint::{Connection, QuicTransportConfig, presets},
};

pub type Failure = Box<dyn std::error::Error + Send + Sync>;

const PROTOCOL: &[u8] = b"symbolon/1";

/// How a connection runs at the moment.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Path {
    /// Straight from one to the other, without a relay between them.
    pub direct: bool,
    /// There and back.
    pub trip: Duration,
    /// Bytes, in both directions.
    pub carried: u64,
}

impl Path {
    fn of(connection: &Connection) -> Option<Path> {
        let paths = connection.paths();
        let path = paths.iter().find(|p| p.is_selected()).or_else(|| paths.iter().next())?;
        let stats = connection.stats();
        Some(Path { direct: path.is_ip(), trip: path.rtt(), carried: stats.udp_rx.bytes + stats.udp_tx.bytes })
    }
}

/// There and back, on the longest of the ways that a connection has.
fn trip(connection: &Connection) -> Duration {
    connection.paths().iter().map(|p| p.rtt()).max().unwrap_or_default()
}

/// One side of the way.
pub struct Far {
    endpoint: Endpoint,
    /// The relays to look for a PC at if it is not where it was.
    relays: Vec<Arc<RelayConfig>>,
    entrances: Mutex<HashMap<EndpointId, Arc<Entrance>>>,
    allowed: Mutex<HashSet<EndpointId>>,
    guests: Mutex<HashMap<EndpointId, Connection>>,
}

fn lock<T>(what: &Mutex<T>) -> MutexGuard<'_, T> {
    what.lock().unwrap_or_else(|broken| broken.into_inner())
}

/// The name of the side that has this secret.
pub fn id_of(secret: &[u8; 32]) -> String {
    SecretKey::from_bytes(secret).public().to_string()
}

fn parse_relays(text: &str) -> Vec<RelayUrl> {
    text.split_whitespace().filter_map(|url| url.parse().ok()).collect()
}

impl Far {
    /// `relays` are addresses with spaces between them. Without any, it uses the public ones of iroh, and with the word "public" these
    /// as well.
    pub async fn start(secret: &[u8; 32], relays: &str) -> Result<Arc<Far>, Failure> {
        let own = RelayMode::custom(parse_relays(relays)).relay_map();
        if own.is_empty() || relays.split_whitespace().any(|word| word == "public") {
            own.extend(&RelayMode::Default.relay_map());
        }
        let mode = RelayMode::Custom(own);
        let relays = mode.relay_map().relays::<Vec<_>>();
        let transport = QuicTransportConfig::builder()
            // enough for 50 Mbit/s over a relay on another continent, and no more that has to wait here if the way is slow
            .send_window(4 * 1024 * 1024)
            // how much of it is really used, is up to [carry::Pace]
            .stream_receive_window((4u32 * 1024 * 1024).into())
            .congestion_controller_factory(Arc::new(calm::CalmConfig::default()))
            .max_concurrent_bidi_streams(256u32.into())
            // the pointer: what is old is worth nothing
            .datagram_send_buffer_size(64 * 1024)
            .build();
        let builder = Endpoint::builder(presets::Minimal)
            .secret_key(SecretKey::from_bytes(secret))
            .alpns(vec![PROTOCOL.to_vec()])
            .relay_mode(mode)
            .dns_resolver(names::system())
            .transport_config(transport);
        #[cfg(feature = "lab")]
        let builder = builder.ca_tls_config(iroh::tls::CaTlsConfig::insecure_skip_verify());
        Ok(Arc::new(Far {
            endpoint: builder.bind().await?,
            relays,
            entrances: Mutex::default(),
            allowed: Mutex::default(),
            guests: Mutex::default(),
        }))
    }

    pub fn id(&self) -> String {
        self.endpoint.id().to_string()
    }

    /// The relay where the other side finds this one, once there is a connection to it.
    pub fn relay(&self) -> Option<String> {
        self.endpoint.home_relay_status().get().iter().find(|r| r.is_connected()).map(|r| r.url().to_string())
    }

    /// Why there is no connection to a relay, if that is known.
    pub fn trouble(&self) -> Option<String> {
        self.endpoint.home_relay_status().get().iter().find_map(|r| r.last_error().map(|e| format!("{e:#}")))
    }

    /// The network has changed. Linux says so by itself, Android only tells its apps.
    pub async fn changed(&self) {
        self.endpoint.network_change().await;
    }

    pub async fn stop(&self) {
        lock(&self.entrances).drain().for_each(|(_, entrance)| entrance.close());
        // the other side hears that it is over, but nobody waits for one that does not answer
        let _ = tokio::time::timeout(Duration::from_secs(2), self.endpoint.close()).await;
    }

    // --- the phone ---------------------------------------------------------------------------------------------------

    /// The door to this PC: a port on 127.0.0.1, for TCP as well as for UDP.
    pub async fn entrance(self: &Arc<Self>, pc: &str) -> Result<Arc<Entrance>, Failure> {
        let pc: EndpointId = pc.parse()?;
        if let Some(known) = lock(&self.entrances).get(&pc) {
            return Ok(known.clone());
        }
        let fresh = Entrance::open(self.endpoint.clone(), pc).await?;
        let mut entrances = lock(&self.entrances);
        // somebody else may have been faster
        Ok(entrances.entry(pc).or_insert(fresh).clone())
    }

    /// Calls the PC, unless there is a connection already. `relay` is where it was the last time.
    pub async fn call(self: &Arc<Self>, pc: &str, relay: &str, patience: Duration) -> Result<(), Failure> {
        let entrance = self.entrance(pc).await?;
        let known: BTreeSet<RelayUrl> = parse_relays(relay).into_iter().collect();
        let all: BTreeSet<RelayUrl> = self.relays.iter().map(|r| r.url.clone()).chain(known.iter().cloned()).collect();
        entrance.call(known, all, patience).await
    }

    // --- the PC ------------------------------------------------------------------------------------------------------

    /// Sees to it that the PC waits at a relay nearby, for as long as this runs. iroh measures the relays in two ways that cannot be
    /// compared, and if the nearest one does not answer in the quicker way, it waits on another continent.
    pub async fn stay_near(&self) {
        let mut left_out = HashSet::new();
        let mut seen = None;
        let mut since = Instant::now();
        while self.relays.len() > 1 {
            tokio::time::sleep(Duration::from_secs(1)).await;
            let home = self.endpoint.home_relay_status().get().iter().find(|r| r.is_connected()).map(|r| r.url().clone());
            // now and then again: a laptop travels, and a relay that was away comes back
            if home == seen && since.elapsed() < Duration::from_secs(600) || home.is_none() && since.elapsed() < Duration::from_secs(20) {
                continue;
            }
            (seen, since) = (home.clone(), Instant::now());
            let Some(home) = home else {
                // without a home, all of them are asked again
                for relay in &self.relays {
                    if left_out.remove(&relay.url) {
                        self.endpoint.insert_relay(relay.url.clone(), relay.clone()).await;
                    }
                }
                continue;
            };
            let trips = names::trips(self.relays.iter().map(|r| r.url.clone())).await;
            let Some((nearest, shortest)) = trips.iter().min_by_key(|(_, trip)| **trip) else { continue };
            if trips.get(&home).is_some_and(|trip| *trip <= *shortest * 2 + Duration::from_millis(10)) {
                continue;
            }
            if left_out.remove(nearest)
                && let Some(relay) = self.relays.iter().find(|r| r.url == *nearest)
            {
                self.endpoint.insert_relay(nearest.clone(), relay.clone()).await;
            }
            // two have to stay: from another one than its home, it may learn its own address
            if self.relays.len() - left_out.len() > 2 {
                self.endpoint.remove_relay(&home).await;
                left_out.insert(home);
            }
        }
    }

    /// The phones that may come in. Whoever is not among them any more has to leave.
    pub fn allow(&self, phones: &str) {
        let allowed: HashSet<EndpointId> = phones.split_whitespace().filter_map(|id| id.parse().ok()).collect();
        *lock(&self.allowed) = allowed.clone();
        for (phone, guest) in lock(&self.guests).iter() {
            if !allowed.contains(phone) {
                guest.close(1u32.into(), b"not allowed");
            }
        }
    }

    /// Takes the phones to `target`, where the PC program listens, and tells of each one that comes, changes its way, or goes (None).
    pub async fn serve(self: Arc<Self>, target: SocketAddr, tell: impl Fn(String, Option<Path>) + Clone + Send + Sync + 'static) {
        while let Some(incoming) = self.endpoint.accept().await {
            let (far, tell) = (self.clone(), tell.clone());
            tokio::spawn(async move {
                let Ok(accepting) = incoming.accept() else { return };
                let Ok(connection) = accepting.await else { return };
                let phone = connection.remote_id();
                if !lock(&far.allowed).contains(&phone) {
                    return connection.close(1u32.into(), b"not allowed");
                }
                // it only calls again if the old connection is of no use any more
                if let Some(old) = lock(&far.guests).insert(phone, connection.clone()) {
                    old.close(2u32.into(), b"replaced");
                }
                exit::carry(connection.clone(), target, |path| tell(phone.to_string(), Some(path))).await;
                let mut guests = lock(&far.guests);
                if guests.get(&phone).is_some_and(|c| c.stable_id() == connection.stable_id()) {
                    guests.remove(&phone);
                    tell(phone.to_string(), None);
                }
            });
        }
    }
}
