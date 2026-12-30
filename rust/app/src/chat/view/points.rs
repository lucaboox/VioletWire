//! Channel points in chat: the balance by the composer, the list of rewards,
//! and a confirmation before any points are spent.
use super::*;
use crate::twitch::{
    channel_points::{self, Points, RedeemError, Refreshed, Reward, Round, Unauthorized},
    playback_session,
};

/// How often playback is sampled, and how often Twitch is asked.
const TICK: Duration = Duration::from_secs(5);
const REFRESH: Duration = Duration::from_secs(60);
const RETRY: Duration = Duration::from_secs(180);
/// Reward tiles in a row.
const COLUMNS: usize = 3;

pub(super) struct ChannelPoints {
    /// The player whose stream this chat belongs to.
    player: Option<gpui::WeakEntity<crate::player::Player>>,
    /// The session the points below were loaded with.
    token: Option<String>,
    points: Option<Points>,
    viewer: Option<u64>,
    /// Played time not yet reported.
    watched: Duration,
    error: Option<SharedString>,
    /// A bonus Twitch would not give; it is not asked for again.
    refused_claim: Option<String>,
    pub(super) open: bool,
    /// The reward being confirmed.
    chosen: Option<Reward>,
    pub(super) message: Entity<TextInput>,
    note: Option<SharedString>,
    /// A redemption whose reply was lost, kept so a retry cannot charge twice.
    unanswered: Option<(String, String)>,
    refresh_now: bool,
    _watch: Option<Task<()>>,
    redeeming: Option<Task<()>>,
}

impl ChannelPoints {
    pub(super) fn new(cx: &mut Context<Chat>) -> Self {
        Self {
            player: None,
            token: None,
            points: None,
            viewer: None,
            watched: Duration::ZERO,
            error: None,
            refused_claim: None,
            open: false,
            chosen: None,
            message: cx.new(|cx| TextInput::message("Message for the streamer", cx)),
            note: None,
            unanswered: None,
            refresh_now: false,
            _watch: None,
            redeeming: None,
        }
    }

    fn forget(&mut self) {
        self.points = None;
        self.viewer = None;
        self.watched = Duration::ZERO;
        self.error = None;
        self.refused_claim = None;
        self.chosen = None;
        self.note = None;
        self.unanswered = None;
        self.redeeming = None;
    }
}

impl Chat {
    pub fn set_player(&mut self, player: gpui::WeakEntity<crate::player::Player>) {
        self.points.player = Some(player);
    }

    /// Starts or stops following the viewer's points as the setting changes.
    pub(super) fn sync_points(&mut self, cx: &mut Context<Self>) {
        let wanted = self.preferences.channel_points && !self.kick;
        if wanted == self.points._watch.is_some() {
            return;
        }
        self.points.forget();
        self.points.token = None;
        self.points.open = false;
        self.points._watch = wanted.then(|| self.watch_points(cx));
        cx.notify();
    }

    fn watch_points(&self, cx: &mut Context<Self>) -> Task<()> {
        let login = self.channel.clone();
        cx.spawn(async move |this, cx| {
            let agent = crate::http::agent();
            let mut next = Instant::now();
            loop {
                let Ok(step) = this.update(cx, |this, cx| this.points_step(&mut next, cx)) else {
                    break;
                };
                if let Some((token, round)) = step {
                    let (agent, login) = (agent.clone(), login.clone());
                    let asked = token.clone();
                    let result = cx
                        .background_executor()
                        .spawn(async move { channel_points::refresh(&agent, &token, &login, round) })
                        .await;
                    let failed = result.is_err();
                    if this.update(cx, |this, cx| this.points_loaded(&asked, result, cx)).is_err() {
                        break;
                    }
                    next = Instant::now() + if failed { RETRY } else { REFRESH };
                }
                cx.background_executor().timer(TICK).await;
            }
        })
    }

    /// One tick: counts played time, and says what to ask Twitch if it is due.
    fn points_step(&mut self, next: &mut Instant, cx: &mut Context<Self>) -> Option<(String, Round)> {
        let token = playback_session::token();
        if token != self.points.token {
            // Linked, unlinked, or another account: nothing carries over.
            self.points.forget();
            self.points.token = token.clone();
            *next = Instant::now();
            cx.notify();
        }
        let playing = self
            .points
            .player
            .as_ref()
            .and_then(|player| player.upgrade())
            .is_some_and(|player| player.read(cx).playing());
        if playing {
            // Never more than a minute owed, however long Twitch was away.
            self.points.watched = (self.points.watched + TICK).min(REFRESH);
        }
        let token = token?;
        if Instant::now() < *next && !std::mem::take(&mut self.points.refresh_now) {
            return None;
        }
        let report = self.points.watched >= REFRESH;
        if report {
            self.points.watched = Duration::ZERO;
        }
        let claim = playing && self.preferences.channel_points_auto_claim;
        let refused_claim = self.points.refused_claim.clone();
        Some((token, Round { viewer: self.points.viewer, report, claim, refused_claim }))
    }

    fn points_loaded(&mut self, token: &str, result: anyhow::Result<Refreshed>, cx: &mut Context<Self>) {
        if self.points.token.as_deref() != Some(token) {
            return;
        }
        match result {
            Ok(refreshed) => {
                self.points.points = Some(refreshed.points);
                self.points.viewer = Some(refreshed.viewer);
                if refreshed.refused_claim.is_some() {
                    self.points.refused_claim = refreshed.refused_claim;
                }
                self.points.error = None;
            }
            Err(error) => {
                if error.is::<Unauthorized>() {
                    playback_session::mark_expired(token);
                }
                self.points.error = Some(error.to_string().into());
            }
        }
        cx.notify();
    }

    pub(super) fn close_points(&mut self, cx: &mut Context<Self>) {
        // Escape leaves the confirmation first, then the panel.
        if self.points.chosen.take().is_none() {
            self.points.open = false;
        }
        self.points.note = None;
        cx.notify();
    }

    fn choose_reward(&mut self, reward: Reward, window: &mut Window, cx: &mut Context<Self>) {
        self.points.note = None;
        self.points.message.update(cx, |input, cx| {
            input.clear(cx);
            if reward.needs_text {
                window.focus(&gpui::Focusable::focus_handle(input, cx));
            }
        });
        self.points.chosen = Some(reward);
        cx.notify();
    }

    fn redeem_chosen(&mut self, cx: &mut Context<Self>) {
        let (Some(reward), Some(token)) = (self.points.chosen.clone(), self.points.token.clone()) else {
            return;
        };
        if self.points.redeeming.is_some() {
            return;
        }
        let text = self.points.message.read(cx).content.trim().to_owned();
        let wanted = format!("{}\n{}\n{text}", reward.id, reward.cost);
        let transaction = match self.points.unanswered.take() {
            Some((same, transaction)) if same == wanted => transaction,
            _ => match transaction_id() {
                Ok(transaction) => transaction,
                Err(error) => {
                    self.points.note = Some(error.to_string().into());
                    cx.notify();
                    return;
                }
            },
        };
        // Kept until Twitch answers, so closing the panel cannot lose it.
        self.points.unanswered = Some((wanted, transaction.clone()));
        self.points.note = None;
        let login = self.channel.clone();
        self.points.redeeming = Some(cx.spawn(async move |this, cx| {
            let title = reward.title.clone();
            let result = cx
                .background_executor()
                .spawn(async move {
                    channel_points::redeem(&crate::http::agent(), &token, &login, &reward, &text, &transaction)
                })
                .await;
            let _ = this.update(cx, |this, cx| {
                this.points.redeeming = None;
                this.points.refresh_now = true;
                this.points.note = Some(match result {
                    Ok(()) => {
                        this.points.unanswered = None;
                        this.points.chosen = None;
                        format!("Redeemed {title}.").into()
                    }
                    Err(RedeemError::Refused(error)) => {
                        this.points.unanswered = None;
                        error.to_string().into()
                    }
                    Err(RedeemError::Unknown) => {
                        "Twitch did not answer. Trying again is safe: it will not charge you twice.".into()
                    }
                });
                cx.notify();
            });
        }));
        cx.notify();
    }

    /// The balance beside the composer's other controls.
    pub(super) fn points_button(&mut self, cx: &mut Context<Self>) -> Option<AnyElement> {
        self.points._watch.as_ref()?;
        let points = self.points.points.as_ref();
        if points.is_some_and(|points| !points.enabled) {
            return None;
        }
        let bonus = points.is_some_and(|points| points.claim_id.is_some());
        let label = points
            .and_then(|points| points.balance)
            .map(crate::format::compact_count)
            .unwrap_or_default();
        let style = if bonus {
            ButtonStyle::Primary
        } else if self.points.open {
            ButtonStyle::Selected
        } else {
            ButtonStyle::Ghost
        };
        let icon = points.and_then(|points| points.icon.clone());
        let icon = icon.and_then(|url| self.image(&url, false, cx));
        let tip = if bonus { "Channel points: a bonus is ready" } else { "Channel points" };
        Some(
            ui::button("channel-points", "", icon.is_none().then_some(Icon::Sparkles), style)
                .children(icon.map(|image| img(ImageSource::Render(image)).size(px(14.)).flex_none()))
                .child(label)
                .h(px(26.))
                .px(px(6.))
                .gap(px(4.))
                .text_size(px(11.))
                .tooltip(move |_, cx| cx.new(|_| ui::Tooltip(tip.into())).into())
                .on_click(cx.listener(|this, _, _, cx| {
                    this.points.open = !this.points.open;
                    this.points.chosen = None;
                    this.points.note = None;
                    if this.points.open {
                        this.points.refresh_now = true;
                        this.settings_open = false;
                        this.picker = false;
                        this.menu = None;
                    }
                    cx.notify();
                }))
                .into_any_element(),
        )
    }

    pub(super) fn points_panel(&mut self, cx: &mut Context<Self>) -> Option<AnyElement> {
        if !self.points.open {
            return None;
        }
        let points = self.points.points.clone();
        let hint = |text: SharedString| {
            div().px(px(10.)).py(px(8.)).text_size(px(12.)).text_color(theme::text_dim()).child(text)
        };
        let title = points.as_ref().and_then(|points| points.name.clone()).unwrap_or_else(|| "Channel points".into());
        let balance = points.as_ref().and_then(|points| points.balance);
        let body = if self.points.token.is_none() {
            hint("Link your Twitch website session in Settings > Account to use channel points.".into()).into_any_element()
        } else if let Some(chosen) = self.points.chosen.clone() {
            self.reward_confirmation(&chosen, balance.unwrap_or(0), cx)
        } else if let Some(points) = &points {
            self.reward_list(points, cx)
        } else if self.points.error.is_none() {
            hint("Loading channel points…".into()).into_any_element()
        } else {
            div().into_any_element()
        };
        let notice = self.points.note.clone().or_else(|| self.points.error.clone());
        Some(
            div()
                .absolute()
                .occlude()
                .bottom(px(if self.replying.is_some() { 158. } else { 100. }))
                .left_2()
                .right_2()
                .max_h(px(390.))
                .p(px(8.))
                .flex()
                .flex_col()
                .gap(px(4.))
                .bg(theme::popup())
                .border_1()
                .border_color(theme::border())
                .rounded(px(10.))
                .shadow_lg()
                .child(
                    div()
                        .flex_none()
                        .px(px(10.))
                        .pb(px(6.))
                        .flex()
                        .items_center()
                        .justify_between()
                        .gap_2()
                        .border_b_1()
                        .border_color(theme::border())
                        .child(
                            div()
                                .min_w_0()
                                .truncate()
                                .text_size(px(12.5))
                                .font_weight(FontWeight::BOLD)
                                .text_color(theme::text())
                                .child(match balance {
                                    Some(balance) => format!("{title} · {}", crate::format::grouped_count(balance)),
                                    None => title,
                                }),
                        )
                        .child(
                            ui::icon_button("close-points", Icon::Close, "Close", false).size(px(22.)).on_click(
                                cx.listener(|this, _, _, cx| {
                                    this.points.chosen = None;
                                    this.close_points(cx);
                                }),
                            ),
                        ),
                )
                .when(points.is_some_and(|points| points.claim_id.is_some()) && self.points.token.is_some(), |panel| {
                    panel.child(self.bonus_row(cx))
                })
                .when_some(notice, |panel, notice| {
                    panel.child(div().flex_none().px(px(10.)).text_size(px(11.5)).text_color(theme::accent_text()).child(notice))
                })
                .child(body)
                .into_any_element(),
        )
    }

    /// A bonus not claimed automatically is claimed on Twitch's own page.
    fn bonus_row(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let login = self.channel.clone();
        div()
            .flex_none()
            .px(px(10.))
            .py(px(4.))
            .flex()
            .items_center()
            .justify_between()
            .gap_2()
            .child(div().min_w_0().text_size(px(12.)).text_color(theme::text()).child("A bonus is ready to claim"))
            .child(
                ui::button("claim-bonus", "Claim on Twitch", Some(Icon::External), ButtonStyle::Primary)
                    .h(px(26.))
                    .on_click(cx.listener(move |_, _, _, cx| {
                        cx.open_url(&format!("https://www.twitch.tv/popout/{login}/chat"));
                    })),
            )
    }

    /// Twitch's grid: a colored tile with the reward's picture and price, and
    /// its name underneath.
    fn reward_list(&mut self, points: &Points, cx: &mut Context<Self>) -> AnyElement {
        if points.rewards.is_empty() {
            return div()
                .px(px(10.))
                .py(px(8.))
                .text_size(px(12.))
                .text_color(theme::text_dim())
                .child("This channel has no rewards to redeem here.")
                .into_any_element();
        }
        let now = crate::twitch::auth::now();
        let balance = points.balance.unwrap_or(0);
        let coin = points.icon.as_deref().and_then(|url| self.image(url, false, cx));
        let mut rows = Vec::new();
        for (row, rewards) in points.rewards.chunks(COLUMNS).enumerate() {
            let mut cells = Vec::new();
            for (column, reward) in rewards.iter().enumerate() {
                let unavailable = reward.unavailable(balance, now);
                let detail = unavailable.or(reward.subscribers_only.then_some("Subscribers only"));
                let chosen = reward.clone();
                let tile = self.reward_tile(reward, coin.clone(), cx);
                cells.push(
                    div()
                        .id(("reward", row * COLUMNS + column))
                        .flex_1()
                        .min_w_0()
                        .p(px(4.))
                        .flex()
                        .flex_col()
                        .gap(px(4.))
                        .rounded(px(10.))
                        .child(tile.when(unavailable.is_some(), |tile| tile.opacity(0.45)))
                        .child(
                            div()
                                .text_center()
                                .text_size(px(11.5))
                                .line_height(px(14.))
                                .line_clamp(2)
                                .text_color(if unavailable.is_some() { theme::text_dim() } else { theme::text() })
                                .child(one_line(&reward.title)),
                        )
                        .when_some(detail, |cell, detail| {
                            cell.child(
                                div().text_center().text_size(px(10.)).text_color(theme::text_dim()).child(detail),
                            )
                        })
                        .when(unavailable.is_none(), |cell| {
                            cell.cursor_pointer().hover(|style| style.bg(theme::surface_hover())).on_click(cx.listener(
                                move |this, _, window, cx| this.choose_reward(chosen.clone(), window, cx),
                            ))
                        })
                        .into_any_element(),
                );
            }
            // Keeps a short last row's tiles as wide as the others.
            cells.resize_with(COLUMNS, || div().flex_1().min_w_0().p(px(4.)).into_any_element());
            rows.push(div().flex_none().flex().gap(px(2.)).children(cells));
        }
        div()
            .id("rewards")
            .flex_1()
            .min_h_0()
            .overflow_y_scroll()
            .flex()
            .flex_col()
            .gap(px(4.))
            .children(rows)
            .into_any_element()
    }

    fn reward_tile(&mut self, reward: &Reward, coin: Option<Arc<RenderImage>>, cx: &mut Context<Self>) -> gpui::Div {
        let picture = reward.image.as_deref().and_then(|url| self.image(url, false, cx));
        div()
            .h(px(88.))
            .flex_none()
            .p(px(6.))
            .flex()
            .flex_col()
            .items_center()
            .justify_between()
            .rounded(px(8.))
            .bg(reward.color.map_or_else(theme::primary, gpui::rgb))
            .child(
                div()
                    .size(px(48.))
                    .flex_none()
                    .when_some(picture, |slot, image| slot.child(img(ImageSource::Render(image)).size(px(48.)))),
            )
            .child(
                // Dark enough to read on any color a streamer picks.
                div()
                    .flex_none()
                    .px(px(6.))
                    .h(px(20.))
                    .flex()
                    .items_center()
                    .gap(px(4.))
                    .rounded(px(5.))
                    .bg(gpui::rgba(0x000000b3))
                    .text_size(px(11.))
                    .font_weight(FontWeight::BOLD)
                    .text_color(gpui::rgb(0xffffff))
                    .children(coin.map(|image| img(ImageSource::Render(image)).size(px(12.)).flex_none()))
                    .child(crate::format::compact_count(reward.cost)),
            )
    }

    fn reward_confirmation(&mut self, reward: &Reward, balance: u64, cx: &mut Context<Self>) -> AnyElement {
        let busy = self.points.redeeming.is_some();
        let coin = self.points.points.as_ref().and_then(|points| points.icon.clone());
        let coin = coin.and_then(|url| self.image(&url, false, cx));
        let tile = self.reward_tile(reward, coin, cx).w(px(92.));
        let ready = !busy
            && reward.unavailable(balance, crate::twitch::auth::now()).is_none()
            && (!reward.needs_text || !self.points.message.read(cx).content.trim().is_empty());
        div()
            .id("reward-confirmation")
            .flex_1()
            .min_h_0()
            .overflow_y_scroll()
            .px(px(10.))
            .py(px(6.))
            .flex()
            .flex_col()
            .gap_2()
            .child(
                div().flex().gap(px(10.)).child(tile).child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .flex()
                        .flex_col()
                        .gap_1()
                        .child(
                            div()
                                .text_size(px(13.))
                                .font_weight(FontWeight::BOLD)
                                .text_color(theme::text())
                                .child(one_line(&reward.title)),
                        )
                        .when_some(reward.prompt.as_deref(), |column, prompt| {
                            column.child(div().text_size(px(12.)).text_color(theme::text_secondary()).child(one_line(prompt)))
                        }),
                ),
            )
            .when(reward.needs_text, |column| column.child(self.points.message.clone()))
            .child(
                div()
                    .flex()
                    .justify_end()
                    .gap_2()
                    .child(ui::button("reward-back", "Back", None, ButtonStyle::Secondary).h(px(29.)).on_click(
                        cx.listener(|this, _, _, cx| {
                            this.points.chosen = None;
                            this.points.note = None;
                            cx.notify();
                        }),
                    ))
                    .child(
                        ui::button(
                            "reward-redeem",
                            if busy {
                                "Redeeming…".to_owned()
                            } else {
                                format!("Redeem for {}", crate::format::grouped_count(reward.cost))
                            },
                            None,
                            if ready { ButtonStyle::Primary } else { ButtonStyle::Disabled },
                        )
                        .h(px(29.))
                        .on_click(cx.listener(move |this, _, _, cx| {
                            if ready {
                                this.redeem_chosen(cx);
                            }
                        })),
                    ),
            )
            .into_any_element()
    }
}

/// Names one redemption, so a repeat of it is not charged again.
fn transaction_id() -> anyhow::Result<String> {
    let bytes = crate::platform::random_bytes::<16>()?;
    Ok(bytes.iter().map(|byte| format!("{byte:02x}")).collect())
}

/// Streamers write these; draw them as one plain paragraph.
fn one_line(text: &str) -> String {
    text.chars().map(|c| if c.is_control() { ' ' } else { c }).take(300).collect()
}
