//! Local CONNECT-IP capacity control.
use tokio::sync::watch;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct H3PacketBudget {
    pub(crate) limit: usize,
    pub(crate) confirmed: bool,
}

pub(crate) async fn wait_for_h3(
    source: &mut Option<watch::Receiver<Option<H3PacketBudget>>>,
) -> Result<Option<H3PacketBudget>, ()> {
    let source = source.as_mut().expect("selected source exists");
    source.changed().await.map_err(|_| ())?;
    Ok(*source.borrow_and_update())
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(crate) struct TcpPacketBudget {
    pub(crate) revision: u64,
    pub(crate) ipv4: Option<usize>,
    pub(crate) ipv6: Option<usize>,
}

pub(crate) struct BudgetPublisher(watch::Sender<TcpPacketBudget>);

impl BudgetPublisher {
    pub(crate) fn new() -> (Self, watch::Receiver<TcpPacketBudget>) {
        let (tx, rx) = watch::channel(TcpPacketBudget::default());
        (Self(tx), rx)
    }

    pub(crate) fn publish(&self, budget: Option<H3PacketBudget>) {
        let (ipv4, ipv6) = match budget {
            Some(budget) => (Some(budget.limit.max(128)), Some(budget.limit.max(1280))),
            None => (None, None),
        };
        self.0.send_if_modified(|current| {
            if current.revision != 0 && (current.ipv4, current.ipv6) == (ipv4, ipv6) {
                return false;
            }
            current.revision = current
                .revision
                .checked_add(1)
                .expect("budget revision exhausted");
            current.ipv4 = ipv4;
            current.ipv6 = ipv6;
            true
        });
    }
}
