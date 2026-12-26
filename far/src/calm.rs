//! How much may be on its way at once.
//!
//! The usual rule, CUBIC, sends more and more until something gets lost. A slow relay loses nothing for a long time, it lets everything
//! wait: a large file in front means that the pointer behind it arrives ten seconds later, and that the phone takes the connection for
//! dead. So this one also looks at the time that packets need. As soon as even the quickest of them had to wait on the way, it holds back
//! until the queue is gone.

use std::{
    any::Any,
    sync::Arc,
    time::{Duration, Instant},
};

use iroh::endpoint::{Controller, ControllerFactory, ControllerMetrics, RttEstimator};
use noq_proto::congestion::{Cubic, CubicConfig};

/// A queue as long as this is not noticed with the finger on the touchpad.
const QUEUE: Duration = Duration::from_millis(100);

/// Holds back as soon as there is a queue. All sizes are in bytes.
#[derive(Debug, Clone)]
struct Brake {
    packet: u64,
    /// What may be on its way, or MAX as long as there was no queue yet.
    limit: u64,
    /// How long a trip takes if nobody has to wait.
    free: Duration,
    held_back: Option<HeldBack>,
    /// A round is over once something arrives that was sent after its beginning.
    round: Instant,
    /// The quickest trip of this round.
    quickest: Duration,
    /// The last time that something got lost. What was sent before that is part of the same trouble.
    lost: Instant,
}

/// The last time that there was a queue.
#[derive(Debug, Clone)]
struct HeldBack {
    /// What was sent before says nothing about the new limit.
    at: Instant,
    /// How many bytes were on their way in one second.
    rate: f64,
    /// The rounds since then.
    rounds: u32,
    /// The packets were not late because of us.
    wrongly: bool,
}

impl Brake {
    fn new(now: Instant, packet: u64) -> Brake {
        Brake { packet, limit: u64::MAX, free: Duration::MAX, held_back: None, round: now, quickest: Duration::MAX, lost: now }
    }

    /// Less than what is on its way without a queue: only when the queue is really gone, one sees how long the trip takes without it.
    fn fits(&self, rate: f64) -> u64 {
        ((0.7 * rate * self.free.as_secs_f64()) as u64).max(3 * self.packet)
    }

    /// Something that was sent then has arrived. `window` is what CUBIC allows, and `full` says that all of it was used.
    fn arrived(&mut self, now: Instant, sent: Instant, bytes: u64, window: u64, full: bool) {
        let trip = now.saturating_duration_since(sent);
        if self.held_back.as_ref().is_some_and(|h| sent < h.at) {
            return;
        }
        self.free = self.free.min(trip);
        self.quickest = self.quickest.min(trip);
        if let (true, Some(held)) = (full, &self.held_back) {
            // an eighth more in each round, or twice as much
            self.limit = (self.limit + if held.wrongly { bytes } else { bytes / 8 + 1 }).min(window.saturating_mul(2));
        }
        if sent < self.round {
            return;
        }
        self.round = now;
        let quickest = std::mem::replace(&mut self.quickest, Duration::MAX);
        if let Some(held) = &mut self.held_back {
            held.rounds += 1;
            let rate = held.rate;
            match held.rounds {
                1 => return,
                2 => {
                    // our queue is gone now. If the trip still takes longer than before, the way has become a longer one
                    held.wrongly = quickest > self.free + QUEUE;
                    self.free = quickest;
                    self.limit = self.limit.max(self.fits(rate));
                    return;
                }
                _ => {}
            }
        }
        if quickest > self.free + QUEUE {
            let rate = self.window(window) as f64 / quickest.as_secs_f64();
            self.limit = self.fits(rate);
            self.held_back = Some(HeldBack { at: now, rate, rounds: 0, wrongly: false });
        } else if quickest > self.free + QUEUE / 4 && self.held_back.as_ref().is_none_or(|h| h.wrongly) {
            // it begins to be full. From here on, twice as much in each round would be a long queue at once
            self.limit = self.window(window);
            self.held_back = Some(HeldBack { at: now, rate: 0.0, rounds: 2, wrongly: false });
        }
    }

    /// Something that was sent then is lost.
    fn lost(&mut self, now: Instant, sent: Instant, window: u64) {
        // otherwise CUBIC does it
        if let Some(held) = &mut self.held_back
            && sent >= self.lost
            && self.limit < window
        {
            self.lost = now;
            held.wrongly = false;
            self.limit = (self.limit / 10 * 7).max(3 * self.packet);
        }
    }

    fn window(&self, window: u64) -> u64 {
        window.min(self.limit)
    }
}

#[derive(Debug, Clone)]
pub struct Calm {
    cubic: Cubic,
    brake: Brake,
}

impl Controller for Calm {
    fn on_ack(&mut self, now: Instant, sent: Instant, bytes: u64, pn: u64, app_limited: bool, rtt: &RttEstimator) {
        self.brake.arrived(now, sent, bytes, self.cubic.window(), !app_limited);
        self.cubic.on_ack(now, sent, bytes, pn, app_limited, rtt);
    }

    fn on_congestion_event(&mut self, now: Instant, sent: Instant, persistent: bool, ecn: bool, lost: u64, largest: u64) {
        self.brake.lost(now, sent, self.cubic.window());
        self.cubic.on_congestion_event(now, sent, persistent, ecn, lost, largest);
    }

    fn on_spurious_congestion_event(&mut self) {
        self.cubic.on_spurious_congestion_event();
    }

    fn on_mtu_update(&mut self, new: u16) {
        self.brake.packet = new.into();
        self.cubic.on_mtu_update(new);
    }

    fn window(&self) -> u64 {
        self.brake.window(self.cubic.window())
    }

    fn metrics(&self) -> ControllerMetrics {
        let mut metrics = self.cubic.metrics();
        metrics.congestion_window = self.window();
        metrics
    }

    fn clone_box(&self) -> Box<dyn Controller> {
        Box::new(self.clone())
    }

    fn initial_window(&self) -> u64 {
        self.cubic.initial_window()
    }

    fn into_any(self: Box<Self>) -> Box<dyn Any> {
        self
    }
}

#[derive(Debug, Default)]
pub struct CalmConfig(Arc<CubicConfig>);

impl ControllerFactory for CalmConfig {
    fn build(self: Arc<Self>, now: Instant, current_mtu: u16) -> Box<dyn Controller> {
        Box::new(Calm { cubic: Cubic::new(self.0.clone(), now, current_mtu), brake: Brake::new(now, current_mtu.into()) })
    }
}

#[cfg(test)]
mod tests {
    use std::collections::VecDeque;

    use super::*;

    const PACKET: u64 = 1200;

    /// Sends for ten seconds over a way that carries `rate` bytes per second, needs `trip` there and back, and never loses anything.
    /// Before that, a trip took only a millisecond. Returns how much of the way it used, and the longest time in the queue, both in the
    /// second half of the time.
    fn run(rate: f64, trip: Duration) -> (f64, Duration) {
        let half = Duration::from_secs(5);
        let start = Instant::now();
        let mut brake = Brake::new(start, PACKET);
        // without a loss, CUBIC takes twice as much in each round
        let mut cubic = 10 * PACKET;
        let mut on_way: VecDeque<(Instant, Instant)> = VecDeque::new();
        let (mut now, mut free_at, mut used, mut longest) = (start + Duration::from_millis(1), start, 0, Duration::ZERO);
        brake.arrived(now, start, PACKET, cubic, false);
        while now < start + 2 * half {
            while (on_way.len() as u64 + 1) * PACKET <= brake.window(cubic) {
                free_at = free_at.max(now) + Duration::from_secs_f64(PACKET as f64 / rate);
                on_way.push_back((now, free_at + trip));
            }
            let (sent, back) = on_way.pop_front().expect("there is always something on its way");
            now = back;
            cubic += PACKET;
            brake.arrived(now, sent, PACKET, cubic, true);
            if now > start + half {
                used += PACKET;
                longest = longest.max((now - sent).saturating_sub(trip));
            }
        }
        (used as f64 / (rate * half.as_secs_f64()), longest)
    }

    #[test]
    fn keeps_the_queue_short_and_the_way_full() {
        for (rate, trip) in [(48e3, 26), (125e3, 60), (2.5e6, 40), (6e6, 25), (6e6, 200), (1.2e6, 240)] {
            let (used, longest) = run(rate, Duration::from_millis(trip));
            println!("{rate} bytes per second, {trip} ms: used {used:.2}, waits {longest:?}");
            assert!(used > 0.9, "{rate} bytes per second, {trip} ms: used {used:.2}");
            // a way over another continent only tells after a while that it is full
            let most = if trip < 100 { 250 } else { 1000 };
            assert!(longest < Duration::from_millis(most),"{rate} bytes per second, {trip} ms: waits {longest:?}");
        }
    }
}
