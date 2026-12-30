//! A viewer's channel points: balance, rewards, and choosing one to redeem.
//! Shared by the desktop client, which includes this file, and Android core.
//!
//! Twitch's official API has none of this for viewers, so these requests go to
//! the website's GraphQL API with the viewer's linked website session, and
//! only while the viewer has channel points turned
//! on. Points come from watching, and Twitch counts that from its player's
//! "minute-watched" reports, so a minute that really played is reported the
//! same way. The approach follows Garries420's VioletWire-Android fork (GPL-3).
//!
//! Claiming a bonus is different. Twitch puts a bot check on that request when
//! it comes from the website's client, and not when it comes from its Android
//! app's, so `claim_bonus` names the Android app, as the fork does. That is only
//! done when the viewer has turned automatic claiming on; otherwise chat links
//! to Twitch's own page. Every function here blocks on the network.

use std::sync::{Mutex, PoisonError};
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

const WEB_CLIENT_ID: &str = "kimne78kx3ncx6brgo4mv6wki5h1ko";
/// Twitch's Android app, for `claim_bonus` alone.
const ANDROID_CLIENT_ID: &str = "kd1unb4b3q4t58fwlpcbzcbnm76a8fp";
const GQL_URL: &str = "https://gql.twitch.tv/gql";
/// A channel can have fifty rewards, each with a few hundred bytes of text.
const MAX_REPLY: u64 = 1024 * 1024;
/// The channel page and its settings script, read for the report address.
const MAX_PAGE: u64 = 4 * 1024 * 1024;
/// Twitch's own limit on a reward's message.
pub const MAX_MESSAGE: usize = 500;

const POINTS_QUERY: &str = "query ChannelPoints($login: String!) { user(login: $login) { \
    id stream { id } channel { \
    self { communityPoints { balance availableClaim { id } } } \
    communityPointsSettings { isEnabled name image { url4x } defaultImage { url4x } customRewards { \
    id title cost prompt pricingType isEnabled isPaused isInStock isSubOnly isUserInputRequired backgroundColor \
    cooldownExpiresAt redemptionsRedeemedCurrentStream \
    maxPerStreamSetting { isEnabled maxPerStream } \
    image { url4x } defaultImage { url4x } } } } } }";
const CLAIM_MUTATION: &str = "mutation ClaimBonus($input: ClaimCommunityPointsInput!) { \
    claimCommunityPoints(input: $input) { claim { id } currentPoints error { code } } }";
const REDEEM_MUTATION: &str = "mutation RedeemReward($input: RedeemCommunityPointsCustomRewardInput!) { \
    redeemCommunityPointsCustomReward(input: $input) { error { code } redemption { id } } }";

/// Twitch no longer accepts the linked website session.
#[derive(Debug)]
pub struct Unauthorized;

impl std::fmt::Display for Unauthorized {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Twitch signed the website session out. Link it again in Settings.")
    }
}

impl std::error::Error for Unauthorized {}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Reward {
    pub id: String,
    pub title: String,
    pub cost: u64,
    pub prompt: Option<String>,
    pub image: Option<String>,
    /// The color of its tile, as 0xRRGGBB.
    #[serde(default)]
    pub color: Option<u32>,
    pub needs_text: bool,
    pub subscribers_only: bool,
    /// Why it could not be redeemed when it was loaded, for a client that
    /// does not ask `unavailable` itself.
    #[serde(default)]
    pub reason: Option<String>,
    #[serde(skip)]
    paused: bool,
    #[serde(skip)]
    in_stock: bool,
    /// When the cooldown ends, in Unix seconds.
    #[serde(skip)]
    cooldown: Option<u64>,
    #[serde(skip)]
    stream_limit_reached: bool,
}

impl Reward {
    /// Why this reward cannot be redeemed now, or `None` when it can.
    pub fn unavailable(&self, balance: u64, now: u64) -> Option<&'static str> {
        if self.paused {
            Some("Paused")
        } else if self.stream_limit_reached {
            Some("Stream limit reached")
        } else if !self.in_stock {
            Some("Out of stock")
        } else if self.cooldown.is_some_and(|ends| ends > now) {
            Some("On cooldown")
        } else if balance < self.cost {
            Some("Not enough points")
        } else {
            None
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Points {
    pub channel_id: String,
    /// The running broadcast; `None` while the channel is offline.
    pub broadcast_id: Option<String>,
    /// What the channel calls its points.
    pub name: Option<String>,
    /// The channel's own points icon, or Twitch's.
    pub icon: Option<String>,
    pub enabled: bool,
    /// `None` when Twitch sent no balance for this viewer.
    pub balance: Option<u64>,
    /// The bonus waiting to be claimed, if any.
    pub claim_id: Option<String>,
    pub rewards: Vec<Reward>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RawReward {
    id: String,
    title: String,
    cost: u64,
    prompt: Option<String>,
    pricing_type: Option<String>,
    is_enabled: bool,
    is_paused: bool,
    is_in_stock: bool,
    is_sub_only: bool,
    is_user_input_required: bool,
    background_color: Option<String>,
    cooldown_expires_at: Option<String>,
    redemptions_redeemed_current_stream: Option<u64>,
    max_per_stream_setting: Option<StreamLimit>,
    image: Option<Picture>,
    default_image: Option<Picture>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct StreamLimit {
    is_enabled: bool,
    max_per_stream: u64,
}

#[derive(Deserialize)]
struct Picture {
    url4x: Option<String>,
}

/// The streamer's own picture, or the one Twitch uses without it.
fn picture(own: Option<Picture>, default: Option<Picture>) -> Option<String> {
    own.and_then(|image| image.url4x).or_else(|| default?.url4x)
}

/// `#9147FF` as a number.
fn color(text: &str) -> Option<u32> {
    let digits = text.strip_prefix('#').filter(|digits| digits.len() == 6)?;
    digits.bytes().all(|b| b.is_ascii_hexdigit()).then(|| u32::from_str_radix(digits, 16).ok())?
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |elapsed| elapsed.as_secs())
}

/// Seconds since the Unix epoch for `2026-11-12T15:04:05Z`.
fn unix_seconds(text: &str) -> Option<u64> {
    let number = |from: usize, to: usize| text.get(from..to)?.parse::<i64>().ok();
    let (year, month, day) = (number(0, 4)?, number(5, 7)?, number(8, 10)?);
    let (hour, minute, second) = (number(11, 13)?, number(14, 16)?, number(17, 19)?);
    if !(1..=12).contains(&month) || !(1..=31).contains(&day) {
        return None;
    }
    // Howard Hinnant's days-from-civil.
    let year = if month <= 2 { year - 1 } else { year };
    let era = year.div_euclid(400);
    let year_of_era = year - era * 400;
    let day_of_year = (153 * ((month + 9) % 12) + 2) / 5 + day - 1;
    let day_of_era = year_of_era * 365 + year_of_era / 4 - year_of_era / 100 + day_of_year;
    let days = era * 146_097 + day_of_era - 719_468;
    u64::try_from(days * 86_400 + hour * 3_600 + minute * 60 + second).ok()
}

/// Twitch's website tokens are short and alphanumeric; anything else is not
/// one, and must never reach a header.
pub fn is_token(token: &str) -> bool {
    (20..=64).contains(&token.len()) && token.bytes().all(|byte| byte.is_ascii_alphanumeric())
}

fn is_login(login: &str) -> bool {
    (1..=25).contains(&login.len()) && login.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
}

/// Streamers write these; keep one line of plain text.
fn clean(text: &str, limit: usize) -> String {
    let line: String = text.chars().map(|c| if c.is_control() { ' ' } else { c }).take(limit).collect();
    line.trim().to_owned()
}

fn is_id(id: &str) -> bool {
    (1..=64).contains(&id.len()) && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
}

fn reward(value: &Value) -> Option<Reward> {
    // Each is read on its own, so one Twitch changes cannot hide the rest.
    let raw = RawReward::deserialize(value).ok()?;
    if !raw.is_enabled || !is_id(&raw.id) || raw.pricing_type.as_deref().is_some_and(|kind| kind != "POINTS") {
        return None;
    }
    Some(Reward {
        id: raw.id,
        title: raw.title,
        cost: raw.cost,
        prompt: raw.prompt.filter(|prompt| !prompt.is_empty()),
        image: picture(raw.image, raw.default_image),
        color: raw.background_color.as_deref().and_then(color),
        needs_text: raw.is_user_input_required,
        subscribers_only: raw.is_sub_only,
        reason: None,
        paused: raw.is_paused,
        in_stock: raw.is_in_stock,
        cooldown: raw.cooldown_expires_at.as_deref().and_then(unix_seconds),
        stream_limit_reached: raw.max_per_stream_setting.is_some_and(|limit| {
            limit.is_enabled && raw.redemptions_redeemed_current_stream.unwrap_or(0) >= limit.max_per_stream
        }),
    })
}

fn parse(data: &Value) -> Result<Points> {
    let user = &data["user"];
    let channel_id = user["id"].as_str().filter(|id| is_id(id)).context("Twitch does not know this channel.")?;
    let own = &user["channel"]["self"]["communityPoints"];
    let settings = &user["channel"]["communityPointsSettings"];
    let mut rewards: Vec<Reward> =
        settings["customRewards"].as_array().into_iter().flatten().filter_map(reward).collect();
    rewards.sort_by_key(|reward| reward.cost);
    let (balance, now) = (own["balance"].as_u64(), now());
    for reward in &mut rewards {
        reward.reason = reward.unavailable(balance.unwrap_or(0), now).map(str::to_owned);
    }
    Ok(Points {
        channel_id: channel_id.to_owned(),
        broadcast_id: user["stream"]["id"].as_str().filter(|id| is_id(id)).map(str::to_owned),
        name: settings["name"].as_str().map(|name| clean(name, 40)).filter(|name| !name.is_empty()),
        icon: picture(
            Option::deserialize(&settings["image"]).ok().flatten(),
            Option::deserialize(&settings["defaultImage"]).ok().flatten(),
        ),
        enabled: settings["isEnabled"].as_bool().unwrap_or(false),
        balance,
        claim_id: own["availableClaim"]["id"].as_str().filter(|id| is_id(id)).map(str::to_owned),
        rewards,
    })
}

/// What went wrong according to a GraphQL reply, in words for the viewer.
fn reply_error(reply: &Value) -> Option<anyhow::Error> {
    let errors = reply["errors"].as_array().filter(|errors| !errors.is_empty())?;
    let is = |wanted: &str| errors.iter().any(|error| error["extensions"]["code"] == wanted);
    Some(if is("Unauthenticated") {
        Unauthorized.into()
    } else if is("IntegrityCheckFailed") {
        anyhow::anyhow!("Twitch only allows this on its own site. Open Twitch to do it there.")
    } else {
        let message = errors[0]["message"].as_str().unwrap_or("unknown error");
        anyhow::anyhow!("Twitch refused: {}", clean(message, 200))
    })
}

fn gql(agent: &ureq::Agent, client: &str, token: &str, query: &str, variables: Value) -> Result<Value> {
    if !is_token(token) {
        return Err(Unauthorized.into());
    }
    let mut response = agent
        .post(GQL_URL)
        .header("Client-ID", client)
        .header("Authorization", &format!("OAuth {token}"))
        .send_json(json!({ "query": query, "variables": variables }))
        .context("Could not reach Twitch.")?;
    match response.status().as_u16() {
        200..=299 => {}
        401 => return Err(Unauthorized.into()),
        status => bail!("Twitch could not load channel points ({status})."),
    }
    let mut reply: Value = response
        .body_mut()
        .with_config()
        .limit(MAX_REPLY)
        .read_json()
        .context("Twitch sent an unexpected reply.")?;
    match reply_error(&reply) {
        Some(error) => Err(error),
        None => Ok(reply["data"].take()),
    }
}

/// The channel's rewards and the viewer's balance there.
fn load(agent: &ureq::Agent, token: &str, login: &str) -> Result<Points> {
    if !is_login(login) {
        bail!("Invalid Twitch channel.");
    }
    parse(&gql(agent, WEB_CLIENT_ID, token, POINTS_QUERY, json!({ "login": login }))?)
}

fn claim_outcome(data: &Value) -> Result<Option<u64>> {
    let outcome = &data["claimCommunityPoints"];
    if let Some(code) = outcome["error"]["code"].as_str() {
        bail!("Twitch did not give the bonus: {}.", clean(code, 60).replace('_', " ").to_ascii_lowercase());
    }
    if !outcome["claim"]["id"].is_string() {
        bail!("Twitch did not confirm the bonus.");
    }
    Ok(outcome["currentPoints"].as_u64())
}

/// Claims the waiting bonus; the new balance, if Twitch says it.
fn claim_bonus(agent: &ureq::Agent, token: &str, channel_id: &str, claim_id: &str) -> Result<Option<u64>> {
    let input = json!({ "input": { "channelID": channel_id, "claimID": claim_id } });
    claim_outcome(&gql(agent, ANDROID_CLIENT_ID, token, CLAIM_MUTATION, input)?)
}

/// A redemption's outcome when it was not a success.
#[derive(Debug)]
pub enum RedeemError {
    /// Nothing was spent.
    Refused(anyhow::Error),
    /// The reply was lost: it may or may not have gone through. Sending the
    /// same transaction again is safe.
    Unknown,
}

fn redeem_outcome(data: &Value) -> Result<(), RedeemError> {
    let outcome = &data["redeemCommunityPointsCustomReward"];
    if let Some(code) = outcome["error"]["code"].as_str() {
        let code = clean(code, 60).replace('_', " ").to_ascii_lowercase();
        return Err(RedeemError::Refused(anyhow::anyhow!("Twitch did not redeem this: {code}.")));
    }
    if outcome["redemption"]["id"].is_string() { Ok(()) } else { Err(RedeemError::Unknown) }
}

/// Spends the viewer's points on `chosen`, once they have confirmed it.
/// `transaction` names the redemption, so Twitch charges once however often
/// it is sent.
pub fn redeem(
    agent: &ureq::Agent,
    token: &str,
    login: &str,
    chosen: &Reward,
    text: &str,
    transaction: &str,
) -> Result<(), RedeemError> {
    use RedeemError::{Refused, Unknown};
    let text = text.trim();
    if chosen.needs_text && text.is_empty() {
        return Err(Refused(anyhow::anyhow!("This reward needs a message.")));
    }
    if text.chars().count() > MAX_MESSAGE {
        return Err(Refused(anyhow::anyhow!("The message can be at most {MAX_MESSAGE} characters.")));
    }
    // The streamer may have changed the price since the list was loaded.
    let points = load(agent, token, login).map_err(Refused)?;
    let Some(reward) = points.rewards.iter().find(|reward| reward.id == chosen.id) else {
        return Err(Refused(anyhow::anyhow!("This reward is no longer offered.")));
    };
    if (reward.cost, &reward.title, &reward.prompt) != (chosen.cost, &chosen.title, &chosen.prompt) {
        return Err(Refused(anyhow::anyhow!("The streamer just changed this reward. Choose it again to see the new details.")));
    }
    if let Some(reason) = reward.unavailable(points.balance.unwrap_or(0), now()) {
        return Err(Refused(anyhow::anyhow!("{reason}.")));
    }
    let input = json!({ "input": {
        "channelID": points.channel_id,
        "rewardID": reward.id,
        "cost": reward.cost,
        "title": reward.title,
        "prompt": reward.prompt,
        "textInput": chosen.needs_text.then_some(text),
        "transactionID": transaction,
    }});
    let sent = agent
        .post(GQL_URL)
        .header("Client-ID", WEB_CLIENT_ID)
        .header("Authorization", &format!("OAuth {token}"))
        .send_json(json!({ "query": REDEEM_MUTATION, "variables": input }));
    // From here the points may be spent, so only a clear answer is a refusal.
    let Ok(mut response) = sent else { return Err(Unknown) };
    if response.status().as_u16() == 401 {
        return Err(Refused(Unauthorized.into()));
    }
    let Ok(reply) = response.body_mut().with_config().limit(MAX_REPLY).read_json::<Value>() else {
        return Err(Unknown);
    };
    match reply_error(&reply) {
        Some(error) => Err(Refused(error)),
        None => redeem_outcome(&reply["data"]),
    }
}

#[derive(Deserialize)]
struct Validation {
    user_id: String,
}

/// The linked session's user ID, which need not be the signed-in account's.
fn viewer_id(agent: &ureq::Agent, token: &str) -> Result<u64> {
    if !is_token(token) {
        return Err(Unauthorized.into());
    }
    let mut response = agent
        .get("https://id.twitch.tv/oauth2/validate")
        .header("Authorization", &format!("OAuth {token}"))
        .call()
        .context("Could not reach Twitch.")?;
    match response.status().as_u16() {
        200 => {}
        401 => return Err(Unauthorized.into()),
        status => bail!("Twitch could not check the website session ({status})."),
    }
    let reply: Validation = response.body_mut().with_config().limit(16 * 1024).read_json()?;
    reply.user_id.parse().context("Twitch sent an unexpected account.")
}

fn is_twitch_https(url: &str) -> bool {
    url.strip_prefix("https://")
        .and_then(|rest| rest.split(['/', '?', '#']).next())
        .is_some_and(|host| {
            host.ends_with(".twitch.tv") && host.bytes().all(|b| b.is_ascii_alphanumeric() || b".-".contains(&b))
        })
}

/// The settings script a channel page names.
fn settings_script(page: &str) -> Option<&str> {
    let start = page.find("https://assets.twitch.tv/config/settings.")?;
    let url = &page[start..];
    let url = &url[..url.find(".js")? + 3];
    (url.len() < 200 && is_twitch_https(url)).then_some(url)
}

/// Where Twitch's player sends its watch reports.
fn report_address(script: &str) -> Option<String> {
    let (_, rest) = script.split_once("\"spade_url\"")?;
    let url = rest.trim_start().strip_prefix(':')?.trim_start().strip_prefix('"')?;
    let url = url[..url.find('"')?].replace("\\/", "/");
    is_twitch_https(&url).then_some(url)
}

/// The report address, looked up once per run.
fn report_url(agent: &ureq::Agent, login: &str) -> Result<String> {
    static FOUND: Mutex<Option<String>> = Mutex::new(None);
    if let Some(url) = FOUND.lock().unwrap_or_else(PoisonError::into_inner).clone() {
        return Ok(url);
    }
    let read = |url: &str| -> Result<String> {
        let mut response = agent.get(url).call().context("Could not reach Twitch.")?;
        Ok(response.body_mut().with_config().limit(MAX_PAGE).read_to_string()?)
    };
    let page = read(&format!("https://www.twitch.tv/{login}"))?;
    let script = read(settings_script(&page).context("Twitch's page has changed.")?)?;
    let url = report_address(&script).context("Twitch's page has changed.")?;
    *FOUND.lock().unwrap_or_else(PoisonError::into_inner) = Some(url.clone());
    Ok(url)
}

fn base64(bytes: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let word = chunk.iter().fold(0u32, |word, byte| word << 8 | u32::from(*byte)) << (8 * (3 - chunk.len()));
        for index in 0..4 {
            out.push(if index <= chunk.len() {
                char::from(ALPHABET[(word >> (18 - 6 * index)) as usize & 63])
            } else {
                '='
            });
        }
    }
    out
}

/// Tells Twitch that one minute of the stream was played.
fn report_minute(agent: &ureq::Agent, login: &str, points: &Points, viewer: u64) -> Result<()> {
    if !is_login(login) {
        bail!("Invalid Twitch channel.");
    }
    let Some(broadcast) = &points.broadcast_id else {
        return Ok(());
    };
    let event = json!([{ "event": "minute-watched", "properties": {
        "channel_id": points.channel_id,
        "broadcast_id": broadcast,
        "player": "site",
        "user_id": viewer,
    }}]);
    let data = base64(event.to_string().as_bytes());
    let response = agent
        .post(&report_url(agent, login)?)
        .send_form([("data", data.as_str())])
        .context("Could not reach Twitch.")?;
    if !response.status().is_success() {
        bail!("Twitch refused a watch report ({}).", response.status().as_u16());
    }
    Ok(())
}

/// What one round with Twitch should do besides loading the points.
pub struct Round {
    /// The session's user ID, once an earlier round has found it.
    pub viewer: Option<u64>,
    /// A played minute is owed.
    pub report: bool,
    /// Claim a waiting bonus.
    pub claim: bool,
    /// A bonus Twitch would not give, not to be asked for again.
    pub refused_claim: Option<String>,
}

#[derive(Serialize)]
pub struct Refreshed {
    pub points: Points,
    pub viewer: u64,
    pub refused_claim: Option<String>,
}

pub fn refresh(agent: &ureq::Agent, token: &str, login: &str, round: Round) -> Result<Refreshed> {
    let viewer = match round.viewer {
        Some(viewer) => viewer,
        None => viewer_id(agent, token)?,
    };
    let mut points = load(agent, token, login)?;
    if round.report
        && points.enabled
        && let Err(error) = report_minute(agent, login, &points, viewer)
    {
        // Points may come slower; the balance and rewards still work.
        eprintln!("[points] {error}");
    }
    let mut refused_claim = None;
    if round.claim
        && let Some(claim) = points.claim_id.clone()
        && round.refused_claim.as_ref() != Some(&claim)
    {
        match claim_bonus(agent, token, &points.channel_id, &claim) {
            Ok(balance) => {
                points.balance = balance.or(points.balance);
                points.claim_id = None;
            }
            Err(error) => {
                // The panel then offers Twitch's own page for this bonus.
                eprintln!("[points] {error}");
                refused_claim = Some(claim);
            }
        }
    }
    Ok(Refreshed { points, viewer, refused_claim })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn raw_reward(id: &str, cost: u64) -> Value {
        json!({
            "id": id, "title": "Hydrate", "cost": cost, "prompt": null, "pricingType": "POINTS",
            "isEnabled": true, "isPaused": false, "isInStock": true, "isSubOnly": false,
            "isUserInputRequired": false, "cooldownExpiresAt": null,
            "redemptionsRedeemedCurrentStream": null,
            "maxPerStreamSetting": { "isEnabled": false, "maxPerStream": 0 }, "image": null,
            "backgroundColor": "#FA1ED2",
            "defaultImage": { "url4x": "https://static-cdn.jtvnw.net/custom-reward-images/default-4.png" },
        })
    }

    fn channel(rewards: Vec<Value>) -> Value {
        json!({ "user": { "id": "26301881", "stream": { "id": "42" }, "channel": {
            "self": { "communityPoints": { "balance": 1500, "availableClaim": { "id": "abc" } } },
            "communityPointsSettings": { "isEnabled": true, "name": "Suffer Points", "image": null,
                "defaultImage": { "url4x": "https://static-cdn.jtvnw.net/channel-points-icons/orb-4.png" }, "customRewards": rewards },
        }}})
    }

    #[test]
    fn reads_balance_bonus_and_rewards_by_price() {
        let mut disabled = raw_reward("off", 1);
        disabled["isEnabled"] = json!(false);
        let mut bits = raw_reward("bits", 1);
        bits["pricingType"] = json!("BITS");
        let points = parse(&channel(vec![
            raw_reward("b", 2000),
            json!({ "id": "broken" }),
            disabled,
            bits,
            raw_reward("a", 500),
        ]))
        .unwrap();
        assert_eq!((points.balance, points.claim_id.as_deref()), (Some(1500), Some("abc")));
        assert_eq!(points.name.as_deref(), Some("Suffer Points"));
        let ids: Vec<&str> = points.rewards.iter().map(|reward| reward.id.as_str()).collect();
        assert_eq!(ids, ["a", "b"]);
        assert!(points.rewards[0].image.is_some());
        assert!(points.icon.is_some_and(|icon| icon.ends_with("orb-4.png")));
    }

    #[test]
    fn a_tile_uses_the_streamers_picture_and_color() {
        let mut raw = raw_reward("a", 1);
        assert_eq!(reward(&raw).unwrap().color, Some(0xFA1ED2));
        raw["image"] = json!({ "url4x": "https://static-cdn.jtvnw.net/own-4.png" });
        raw["backgroundColor"] = json!("#+12345");
        let own = reward(&raw).unwrap();
        assert_eq!((own.image.as_deref(), own.color), (Some("https://static-cdn.jtvnw.net/own-4.png"), None));
    }

    #[test]
    fn a_viewer_without_points_has_no_balance() {
        let mut data = channel(Vec::new());
        data["user"]["channel"]["self"]["communityPoints"] = Value::Null;
        let points = parse(&data).unwrap();
        assert_eq!((points.balance, points.claim_id), (None, None));
        assert!(parse(&json!({ "user": null })).is_err());
    }

    #[test]
    fn says_why_a_reward_is_unavailable() {
        let check = |key: &str, value: Value| {
            let mut raw = raw_reward("a", 500);
            raw[key] = value;
            reward(&raw).unwrap().unavailable(1500, 1_000)
        };
        assert_eq!(check("cost", json!(1500)), None);
        assert_eq!(check("cost", json!(1501)), Some("Not enough points"));
        assert_eq!(check("isPaused", json!(true)), Some("Paused"));
        assert_eq!(check("isInStock", json!(false)), Some("Out of stock"));
        assert_eq!(check("cooldownExpiresAt", json!("2026-12-30T00:00:00Z")), Some("On cooldown"));
        assert_eq!(check("cooldownExpiresAt", json!("1970-01-01T00:00:00Z")), None);
        let mut limited = raw_reward("a", 500);
        limited["maxPerStreamSetting"] = json!({ "isEnabled": true, "maxPerStream": 2 });
        limited["redemptionsRedeemedCurrentStream"] = json!(2);
        assert_eq!(reward(&limited).unwrap().unavailable(1500, 0), Some("Stream limit reached"));
    }

    #[test]
    fn tells_refusals_from_lost_replies() {
        let outcome = |value: Value| redeem_outcome(&json!({ "redeemCommunityPointsCustomReward": value }));
        assert!(outcome(json!({ "error": null, "redemption": { "id": "r" } })).is_ok());
        assert!(matches!(outcome(Value::Null), Err(RedeemError::Unknown)));
        let Err(RedeemError::Refused(error)) = outcome(json!({ "error": { "code": "NOT_ENOUGH_POINTS" } })) else {
            panic!("expected a refusal");
        };
        assert_eq!(error.to_string(), "Twitch did not redeem this: not enough points.");
    }

    #[test]
    fn a_claim_needs_confirmation() {
        let outcome = |value: Value| claim_outcome(&json!({ "claimCommunityPoints": value }));
        assert_eq!(outcome(json!({ "claim": { "id": "c" }, "currentPoints": 1550, "error": null })).unwrap(), Some(1550));
        assert!(outcome(json!({ "claim": null, "error": { "code": "NOT_FOUND" } })).is_err());
        assert!(outcome(Value::Null).is_err());
    }

    #[test]
    fn explains_graphql_errors() {
        let error = |code: &str| {
            reply_error(&json!({ "errors": [{ "message": "no", "extensions": { "code": code } }], "data": null })).unwrap()
        };
        assert!(error("Unauthenticated").is::<Unauthorized>());
        assert!(error("IntegrityCheckFailed").to_string().contains("its own site"));
        assert!(reply_error(&json!({ "data": {} })).is_none());
    }

    #[test]
    fn finds_only_twitchs_report_address() {
        let page = r#"<script src="https://assets.twitch.tv/config/settings.6f79.js"></script>"#;
        assert_eq!(settings_script(page), Some("https://assets.twitch.tv/config/settings.6f79.js"));
        assert_eq!(
            report_address(r#"{"spade_url":"https:\/\/spade.twitch.tv\/track"}"#).as_deref(),
            Some("https://spade.twitch.tv/track")
        );
        assert_eq!(report_address(r#"{"spade_url":"https://spade.twitch.tv.evil.example/"}"#), None);
        assert_eq!(report_address(r#"{"spade_url":"https://x@evil.example/.twitch.tv"}"#), None);
    }

    #[test]
    fn encodes_base64() {
        for (plain, encoded) in [("", ""), ("f", "Zg=="), ("fo", "Zm8="), ("foo", "Zm9v"), ("foob", "Zm9vYg==")] {
            assert_eq!(base64(plain.as_bytes()), encoded);
        }
    }

    #[test]
    fn a_reward_survives_the_trip_to_android() {
        let points = parse(&channel(vec![raw_reward("a", 5000)])).unwrap();
        assert_eq!(points.rewards[0].reason.as_deref(), Some("Not enough points"));
        let sent = serde_json::to_string(&points.rewards[0]).unwrap();
        let back: Reward = serde_json::from_str(&sent).unwrap();
        assert_eq!((back.id, back.cost, back.title), ("a".into(), 5000, "Hydrate".into()));
    }

    /// Reads a real channel's rewards without an account. Needs the network:
    /// `cargo test -p violetwire-core -- --ignored live_`.
    #[test]
    #[ignore]
    fn live_query_matches_twitch() {
        let agent: ureq::Agent = ureq::Agent::config_builder().http_status_as_error(false).build().into();
        let reply: Value = agent
            .post(GQL_URL)
            .header("Client-ID", WEB_CLIENT_ID)
            .send_json(json!({ "query": POINTS_QUERY, "variables": { "login": "sodapoppin" } }))
            .unwrap()
            .body_mut()
            .read_json()
            .unwrap();
        assert!(reply_error(&reply).is_none(), "{reply}");
        let points = parse(&reply["data"]).unwrap();
        assert!(points.enabled && !points.rewards.is_empty() && points.icon.is_some());
        assert!(points.rewards.iter().all(|reward| reward.image.is_some() && reward.color.is_some()));
        assert!(is_twitch_https(&report_url(&agent, "sodapoppin").unwrap()));
    }
}
