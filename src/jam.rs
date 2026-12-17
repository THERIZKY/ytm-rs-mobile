//! Desktop adapter over [`ytm_core::jam`].
//!
//! Connects Listen Together ("Jam") rooms onto the desktop backend's Tokio runtime
//! and exposes the non-blocking `try_recv()` channel that `ui::jam` polls every frame.

use std::sync::Arc;

use crossbeam_channel::{Receiver, unbounded};

pub use ytm_core::jam::{
    Cmd, Event, GuestCap, Member, QueueEntry, RoomState, Tick, is_video_id, new_code, normalize_code, share_link,
};

pub struct Jam {
    pub code: String,
    inner: ytm_core::jam::JamClient,
    events: Receiver<Event>,
}

impl Jam {
    /// Channel-backed connection for checking the UI's outbound commands without a relay.
    #[cfg(test)]
    pub(crate) fn test_connection() -> (Jam, impl FnMut() -> Vec<serde_json::Value>) {
        let (inner, read) = ytm_core::jam::JamClient::test_channel("ABC234".into());
        let (_, events) = unbounded();
        (Jam { code: "ABC234".into(), inner, events }, read)
    }

    /// Connect to room `code`: `create` starts it (we're the host), otherwise join.
    pub fn start(backend: &crate::backend::Backend, code: String, create: bool, name: String) -> Jam {
        let (ev_tx, ev_rx) = unbounded();
        let wake = backend.clone();
        let on_event = Arc::new(move |ev: ytm_core::jam::CoreEvent| {
            if let Some(desktop_ev) = ev.into_desktop_event() {
                let _ = ev_tx.send(desktop_ev);
                wake.wake();
            }
        });
        let cfg = ytm_core::jam::JamConfig {
            code: code.clone(),
            create,
            name,
            server_url: None,
            initial_permissions: None,
        };
        let inner = match ytm_core::jam::JamClient::prepare(cfg, on_event.clone()) {
            Ok((client, fut)) => {
                backend.spawn(fut);
                client
            }
            Err(e) => {
                on_event(ytm_core::jam::CoreEvent::Closed(ytm_core::jam::CloseCode::BadRequest(e.to_string())));
                let (stub, _) = ytm_core::jam::JamClient::test_channel(code.clone());
                stub
            }
        };
        Jam { code, inner, events: ev_rx }
    }

    pub fn try_recv(&self) -> Option<Event> {
        self.events.try_recv().ok()
    }

    pub fn send_state(&self, s: &RoomState) {
        self.inner.send_state(s);
    }

    pub fn send_tick(&self, t: &Tick) {
        self.inner.send_tick(t);
    }

    /// Host: let guests control playback (`on`) and add songs (`queue`).
    pub fn set_control(&self, on: bool, queue: bool) {
        self.inner.set_control(on, queue);
    }

    pub fn request(&self, cmd: Cmd) {
        self.inner.request(cmd);
    }

    /// Host: close the room for everyone.
    pub fn end(&self) {
        self.inner.end();
    }

    pub fn leave(&self) {
        self.inner.leave();
    }
}
