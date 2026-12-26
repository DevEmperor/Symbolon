//! Finds the addresses of the relays the way every other program does. iroh would read the settings of the system by itself, which
//! Android does not let it do.

use std::{
    collections::HashMap,
    net::{IpAddr, Ipv4Addr, Ipv6Addr},
    time::{Duration, Instant},
};

use iroh::{
    RelayUrl,
    dns::{BoxIter, DnsError, DnsResolver, Resolver, TxtRecordData},
};
use n0_error::{AnyError, e};
use tokio::{net::TcpStream, task::JoinSet, time::timeout};

type Answer<T> = std::pin::Pin<Box<dyn Future<Output = Result<BoxIter<T>, DnsError>> + Send>>;

#[derive(Debug)]
struct System;

pub fn system() -> DnsResolver {
    DnsResolver::custom(System)
}

fn look_up<T: Send + 'static>(host: String, take: fn(IpAddr) -> Option<T>) -> Answer<T> {
    Box::pin(async move {
        let found = tokio::net::lookup_host((host, 0)).await.map_err(|e| e!(DnsError::Resolve { source: AnyError::from_std(e) }))?;
        let found: Vec<T> = found.filter_map(|address| take(address.ip())).collect();
        Ok(Box::new(found.into_iter()) as BoxIter<T>)
    })
}

impl Resolver for System {
    fn lookup_ipv4(&self, host: String) -> Answer<Ipv4Addr> {
        look_up(host, |ip| match ip {
            IpAddr::V4(ip) => Some(ip),
            IpAddr::V6(_) => None,
        })
    }

    fn lookup_ipv6(&self, host: String) -> Answer<Ipv6Addr> {
        look_up(host, |ip| match ip {
            IpAddr::V6(ip) => Some(ip),
            IpAddr::V4(_) => None,
        })
    }

    /// Only needed to look for somebody by their key, which Symbolon does not do.
    fn lookup_txt(&self, _host: String) -> Answer<TxtRecordData> {
        Box::pin(async { Ok(Box::new(std::iter::empty()) as BoxIter<TxtRecordData>) })
    }

    fn clear_cache(&self) {}

    fn reset(&self) -> Box<dyn Resolver> {
        Box::new(System)
    }
}

/// How long it takes to the relays and back. One that does not answer within three seconds is left out.
pub async fn trips(relays: impl Iterator<Item = RelayUrl>) -> HashMap<RelayUrl, Duration> {
    let mut asked = JoinSet::new();
    for relay in relays {
        asked.spawn(async move { timeout(Duration::from_secs(3), trip(&relay)).await.ok().flatten().map(|trip| (relay, trip)) });
    }
    let mut trips = HashMap::new();
    while let Some(answer) = asked.join_next().await {
        trips.extend(answer.ok().flatten());
    }
    trips
}

async fn trip(relay: &RelayUrl) -> Option<Duration> {
    let address = tokio::net::lookup_host((relay.host_str()?, relay.port_or_known_default()?)).await.ok()?.next()?;
    let mut shortest = None;
    for _ in 0..2 {
        let began = Instant::now();
        TcpStream::connect(address).await.ok()?;
        shortest = shortest.into_iter().chain([began.elapsed()]).min();
    }
    shortest
}
